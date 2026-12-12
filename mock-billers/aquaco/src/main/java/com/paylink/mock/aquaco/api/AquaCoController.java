package com.paylink.mock.aquaco.api;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.util.xml.DomUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

@RestController
class AquaCoController {

  private static final String SOAP_ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/";
  private static final Pattern CUSTOMER_NUMBER = Pattern.compile("[0-9]{10}");
  private static final Pattern DECIMAL_AMOUNT = Pattern.compile("[0-9]+(?:\\.[0-9]+)?");
  private static final Pattern REFERENCE = Pattern.compile("[A-Za-z0-9._-]{1,64}");

  private final BigDecimal billAmount;
  private final String refusalCustomer;
  private final Duration paymentDelay;
  private final ConcurrentMap<String, Payment> payments = new ConcurrentHashMap<>();

  AquaCoController(
      @Value("${aquaco.bill-amount-egp}") BigDecimal billAmount,
      @Value("${aquaco.refusal-customer-number}") String refusalCustomer,
      @Value("${aquaco.payment-delay}") Duration paymentDelay) {
    this.billAmount = billAmount.setScale(2, RoundingMode.HALF_UP);
    this.refusalCustomer = refusalCustomer;
    this.paymentDelay = paymentDelay;
    if (this.billAmount.signum() <= 0
        || refusalCustomer == null
        || !CUSTOMER_NUMBER.matcher(refusalCustomer).matches()
        || paymentDelay.isNegative()
        || paymentDelay.compareTo(Duration.ofSeconds(10)) > 0) {
      throw new IllegalArgumentException(
          "Invalid AquaCo bill amount, refusal customer or payment delay");
    }
  }

  @GetMapping("/health")
  Map<String, String> health() {
    return Map.of("status", "UP");
  }

  @PostMapping(value = "/soap", consumes = MediaType.TEXT_XML_VALUE)
  ResponseEntity<String> soap(@RequestBody String request) {
    Element operation = operation(request);
    String response =
        switch (operation.getLocalName()) {
          case "Inquiry" -> inquiry(operation);
          case "Payment" -> payment(operation);
          case "Status" -> status(operation);
          default -> throw badRequest("Unknown SOAP operation");
        };
    return ResponseEntity.ok()
        .contentType(MediaType.TEXT_XML)
        .body(
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?><soap:Envelope xmlns:soap=\""
                + SOAP_ENVELOPE
                + "\"><soap:Body>"
                + response
                + "</soap:Body></soap:Envelope>");
  }

  private String inquiry(Element operation) {
    String customer = requireCustomer(field(operation, "CustomerNumber"));
    return "<InquiryResponse><CustomerNumber>"
        + customer
        + "</CustomerNumber><AmountEGP>"
        + billAmount.toPlainString()
        + "</AmountEGP><BillRef>AQ-INV-"
        + customer
        + "</BillRef></InquiryResponse>";
  }

  private String payment(Element operation) {
    String customer = requireCustomer(field(operation, "CustomerNumber"));
    String reference = requireReference(field(operation, "PayLinkRef"));
    BigDecimal amount = positiveAmount(field(operation, "AmountEGP"));
    Payment proposed = new Payment(customer, amount, resultFor(customer, reference, amount));

    // Record the result before delaying the reply: a client can time out and then query it.
    Payment previous = payments.putIfAbsent(reference, proposed);
    if (previous != null && !previous.equals(proposed)) {
      throw new ResponseStatusException(
          HttpStatus.CONFLICT, "Reference already used for another payment");
    }
    awaitPaymentDelay();
    return resultXml("PaymentResponse", previous == null ? proposed.result() : previous.result());
  }

  private String status(Element operation) {
    String reference = requireReference(field(operation, "PayLinkRef"));
    Payment payment = payments.get(reference);
    if (payment == null) {
      throw new ResponseStatusException(HttpStatus.NOT_FOUND, "Unknown PayLink reference");
    }
    return resultXml("StatusResponse", payment.result());
  }

  private PaymentResult resultFor(String customer, String reference, BigDecimal amount) {
    if (refusalCustomer.equals(customer) || amount.compareTo(billAmount) > 0) {
      return PaymentResult.refused("OVER_BILL");
    }
    return PaymentResult.confirmed("AQ-" + reference);
  }

  private void awaitPaymentDelay() {
    try {
      Thread.sleep(paymentDelay.toMillis());
    } catch (InterruptedException interrupted) {
      Thread.currentThread().interrupt();
      throw new ResponseStatusException(
          HttpStatus.SERVICE_UNAVAILABLE, "Payment reply interrupted", interrupted);
    }
  }

  private static String resultXml(String element, PaymentResult result) {
    String body = "<Result>" + result.result() + "</Result>";
    if (result.receipt() != null) {
      body += "<Receipt>" + result.receipt() + "</Receipt>";
    }
    if (result.code() != null) {
      body += "<Code>" + result.code() + "</Code>";
    }
    return "<" + element + ">" + body + "</" + element + ">";
  }

  private static Element operation(String xml) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      Element envelope =
          factory
              .newDocumentBuilder()
              .parse(new InputSource(new StringReader(xml)))
              .getDocumentElement();
      if (!SOAP_ENVELOPE.equals(envelope.getNamespaceURI())
          || !"Envelope".equals(envelope.getLocalName())) {
        throw badRequest("Expected a SOAP 1.1 envelope");
      }
      Element body = DomUtils.getChildElementByTagName(envelope, "Body");
      if (body == null) {
        throw badRequest("Missing SOAP body");
      }
      for (Node node = body.getFirstChild(); node != null; node = node.getNextSibling()) {
        if (node instanceof Element element) {
          return element;
        }
      }
      throw badRequest("Missing SOAP operation");
    } catch (SAXException | IOException | ParserConfigurationException malformed) {
      throw new ResponseStatusException(
          HttpStatus.BAD_REQUEST, "Malformed SOAP request", malformed);
    }
  }

  private static String field(Element operation, String name) {
    Element element = DomUtils.getChildElementByTagName(operation, name);
    return element == null ? null : element.getTextContent().trim();
  }

  private static String requireCustomer(String customer) {
    if (customer == null || !CUSTOMER_NUMBER.matcher(customer).matches()) {
      throw badRequest("Expected a 10-digit customer number");
    }
    return customer;
  }

  private static String requireReference(String reference) {
    if (reference == null || !REFERENCE.matcher(reference).matches()) {
      throw badRequest(
          "Expected a PayLink reference of letters, digits, dots, dashes or underscores");
    }
    return reference;
  }

  private static BigDecimal positiveAmount(String value) {
    if (value == null || !DECIMAL_AMOUNT.matcher(value).matches()) {
      throw badRequest("Expected a decimal amount in EGP");
    }
    BigDecimal amount = new BigDecimal(value).setScale(2, RoundingMode.HALF_UP);
    if (amount.signum() <= 0) {
      throw badRequest("Expected a positive amount in EGP");
    }
    return amount;
  }

  private static ResponseStatusException badRequest(String reason) {
    return new ResponseStatusException(HttpStatus.BAD_REQUEST, reason);
  }

  private record Payment(String customer, BigDecimal amount, PaymentResult result) {}

  private record PaymentResult(String result, String receipt, String code) {

    static PaymentResult confirmed(String receipt) {
      return new PaymentResult("CONFIRMED", receipt, null);
    }

    static PaymentResult refused(String code) {
      return new PaymentResult("REFUSED", null, code);
    }
  }
}
