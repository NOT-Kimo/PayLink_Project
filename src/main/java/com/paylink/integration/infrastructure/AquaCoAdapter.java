package com.paylink.integration.infrastructure;

import com.paylink.integration.api.BillerInquiry;
import com.paylink.integration.api.BillerInquiryResult;
import com.paylink.integration.api.BillerOutcome;
import com.paylink.integration.api.BillerResult;
import com.paylink.integration.api.BillerStatusQuery;
import com.paylink.integration.api.BillerSubmission;
import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Optional;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** AquaCo v1 SOAP-style XML adapter. Provider XML and error codes stay inside this class. */
@Component
public class AquaCoAdapter implements BillerAdapter {

  private static final String SOAP_NAMESPACE = "http://schemas.xmlsoap.org/soap/envelope/";

  private final String billerCode;
  private final URI baseUrl;
  private final Duration deadline;
  private final HttpClient client;

  public AquaCoAdapter(
      @Value("${paylink.integration.adapters.aquaco.biller-code:AQUACO}") String billerCode,
      @Value("${paylink.integration.adapters.aquaco.base-url:http://localhost:8082}")
          String baseUrl,
      @Value("${paylink.integration.deadline:10s}") Duration deadline) {
    if (billerCode == null || billerCode.isBlank()) {
      throw new IllegalArgumentException("AquaCo biller code is required");
    }
    this.billerCode = billerCode.strip();
    this.baseUrl = BillerHttp.absoluteHttpUri(baseUrl, "AquaCo base URL");
    this.deadline = BillerHttp.positiveDeadline(deadline);
    this.client = BillerHttp.client(deadline);
  }

  @Override
  public String billerCode() {
    return billerCode;
  }

  @Override
  public BillerInquiryResult inquire(BillerInquiry request) {
    Optional<String> customer = BillerHttp.input(request.inputs(), "customer_number");
    if (customer.isEmpty()) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT, "INVALID_INPUT", "A customer number is required.");
    }
    String operation =
        "<Inquiry><CustomerNumber>" + xml(customer.get()) + "</CustomerNumber></Inquiry>";
    HttpRequest httpRequest = soapRequest(operation);
    Optional<HttpResponse<String>> response = BillerHttp.send(client, httpRequest);
    if (response.isEmpty() || !successful(response.get().statusCode())) {
      return BillerInquiryResult.failed(
          BillerOutcome.NO_FINAL_RESULT,
          "PROVIDER_UNAVAILABLE",
          "AquaCo did not return a final result.");
    }
    Optional<Document> document = parse(response.get().body());
    if (document.isEmpty()) {
      return unexpectedInquiry();
    }
    Optional<String> amountText = firstText(document.get(), "AmountEGP");
    if (amountText.isEmpty()) {
      return unexpectedInquiry();
    }
    BigDecimal amount;
    try {
      amount = new BigDecimal(amountText.get());
    } catch (NumberFormatException invalid) {
      return unexpectedInquiry();
    }
    if (amount.signum() <= 0) {
      return unexpectedInquiry();
    }
    return BillerInquiryResult.quoted(amount, firstText(document.get(), "BillRef"));
  }

  @Override
  public BillerResult submit(BillerSubmission request) {
    Optional<String> customer = BillerHttp.input(request.inputs(), "customer_number");
    if (customer.isEmpty()) {
      return BillerResult.noFinalResult("INVALID_INPUT", "A customer number is required.");
    }
    String operation =
        "<Payment><CustomerNumber>"
            + xml(customer.get())
            + "</CustomerNumber><PayLinkRef>"
            + xml(request.paymentReference())
            + "</PayLinkRef><AmountEGP>"
            + request.billAmount().toPlainString()
            + "</AmountEGP></Payment>";
    return exchange(soapRequest(operation));
  }

  @Override
  public BillerResult queryStatus(BillerStatusQuery request) {
    String operation =
        "<Status><PayLinkRef>" + xml(request.paymentReference()) + "</PayLinkRef></Status>";
    return exchange(soapRequest(operation));
  }

  private BillerResult exchange(HttpRequest request) {
    Optional<HttpResponse<String>> response = BillerHttp.send(client, request);
    if (response.isEmpty()) {
      return BillerResult.noFinalResult(
          "PROVIDER_UNAVAILABLE", "AquaCo did not return a final result.");
    }
    int status = response.get().statusCode();
    if (!successful(status)) {
      if (status == 409) {
        return BillerResult.noFinalResult(
            "REFERENCE_CONFLICT", "AquaCo reported a conflicting payment reference.");
      }
      if (status == 400) {
        return BillerResult.noFinalResult(
            "PROVIDER_REJECTED_REQUEST", "AquaCo rejected the request as invalid.");
      }
      return BillerResult.noFinalResult(
          "PROVIDER_UNAVAILABLE", "AquaCo did not return a final result.");
    }
    Optional<Document> document = parse(response.get().body());
    if (document.isEmpty()) {
      return unexpected();
    }
    Optional<String> result = firstText(document.get(), "Result");
    if (result.isEmpty()) {
      return unexpected();
    }
    String code = firstText(document.get(), "Code").orElse(null);
    String receipt = firstText(document.get(), "Receipt").orElse(null);
    return switch (result.get()) {
      case "CONFIRMED" -> BillerResult.confirmed(receipt);
      case "REFUSED" -> refusal(code);
      default -> unexpected();
    };
  }

  private static BillerResult refusal(String providerCode) {
    if ("OVER_BILL".equals(providerCode)) {
      return BillerResult.refused("AMOUNT_EXCEEDS_BILL", "Payment exceeds the bill amount.");
    }
    return BillerResult.refused("PROVIDER_DECLINED", "AquaCo refused the payment.");
  }

  private HttpRequest soapRequest(String operation) {
    String envelope =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?><soap:Envelope xmlns:soap=\""
            + SOAP_NAMESPACE
            + "\"><soap:Body>"
            + operation
            + "</soap:Body></soap:Envelope>";
    return HttpRequest.newBuilder(baseUrl.resolve("/soap"))
        .timeout(deadline)
        .header("Content-Type", "text/xml")
        .header("Accept", "text/xml")
        .POST(HttpRequest.BodyPublishers.ofString(envelope))
        .build();
  }

  private static Optional<Document> parse(String xml) {
    try {
      DocumentBuilderFactory factory = DocumentBuilderFactory.newDefaultNSInstance();
      factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
      return Optional.of(
          factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))));
    } catch (ParserConfigurationException | SAXException | IOException malformed) {
      return Optional.empty();
    }
  }

  private static Optional<String> firstText(Document document, String elementName) {
    NodeList nodes = document.getElementsByTagName(elementName);
    if (nodes.getLength() == 0 || !(nodes.item(0) instanceof Element element)) {
      return Optional.empty();
    }
    String text = element.getTextContent();
    if (text == null || text.isBlank()) {
      return Optional.empty();
    }
    return Optional.of(text.strip());
  }

  private static String xml(String value) {
    return value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;");
  }

  private static boolean successful(int status) {
    return status / 100 == 2;
  }

  private static BillerResult unexpected() {
    return BillerResult.noFinalResult(
        "UNEXPECTED_RESPONSE", "AquaCo returned an unrecognized payment outcome.");
  }

  private static BillerInquiryResult unexpectedInquiry() {
    return BillerInquiryResult.failed(
        BillerOutcome.NO_FINAL_RESULT,
        "UNEXPECTED_RESPONSE",
        "AquaCo returned an unrecognized inquiry response.");
  }
}
