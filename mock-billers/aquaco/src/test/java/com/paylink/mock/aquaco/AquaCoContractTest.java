package com.paylink.mock.aquaco;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import java.io.StringReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import javax.xml.parsers.DocumentBuilderFactory;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.autoconfigure.EnableAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.Configuration;
import org.springframework.util.xml.DomUtils;
import org.w3c.dom.Element;
import org.xml.sax.InputSource;
import tools.jackson.databind.ObjectMapper;

@SpringBootTest(
    classes = AquaCoContractTest.TestServer.class,
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AquaCoContractTest {

  private static final String SOAP_ENVELOPE = "http://schemas.xmlsoap.org/soap/envelope/";
  private final HttpClient client = HttpClient.newHttpClient();

  @LocalServerPort private int port;
  @Autowired private ObjectMapper json;

  @AfterEach
  void closeClient() {
    client.close();
  }

  @Test
  void healthReportsUp() throws Exception {
    var response =
        client.send(request("/health").GET().build(), HttpResponse.BodyHandlers.ofString());
    assertEquals(200, response.statusCode(), () -> "GET /health: " + response.body());
    assertEquals("UP", json.readTree(response.body()).path("status").asString());
  }

  @Test
  void payingTheQuotedBillConfirmsAfterTheNormalDelayAndKeepsOneReceipt() throws Exception {
    String customer = "2000000001";
    String reference = "PL-AQUA-PAID";
    String amount = quote(customer);
    assertEquals("350.00", amount);
    assertEquals(404, postSoap("Status", referenceField(reference)).statusCode());

    long started = System.nanoTime();
    Element payment = pay(customer, reference, amount);
    Duration elapsed = Duration.ofNanos(System.nanoTime() - started);
    assertThat(elapsed).isBetween(Duration.ofSeconds(2), Duration.ofSeconds(4));
    String receipt = confirmedReceipt(payment);

    assertEquals(receipt, confirmedReceipt(status(reference)));
    assertEquals(receipt, confirmedReceipt(pay(customer, reference, amount)));
  }

  @ParameterizedTest
  @CsvSource({"2000000001, 350.01, PL-AQUA-OVER", "2000000009, 350.00, PL-AQUA-REFUSAL"})
  void refusedPaymentsKeepTheOverBillCodeOnStatus(String customer, String amount, String reference)
      throws Exception {
    assertEquals("350.00", quote(customer));
    assertOverBill(pay(customer, reference, amount));
    assertOverBill(status(reference));
  }

  private String quote(String customer) throws Exception {
    Element inquiry = reply("Inquiry", "<CustomerNumber>" + customer + "</CustomerNumber>");
    return child(inquiry, "AmountEGP").getTextContent();
  }

  private Element pay(String customer, String reference, String amount) throws Exception {
    String fields =
        """
        <CustomerNumber>%s</CustomerNumber>
        <PayLinkRef>%s</PayLinkRef>
        <AmountEGP>%s</AmountEGP>
        """
            .formatted(customer, reference, amount);
    return reply("Payment", fields);
  }

  private Element status(String reference) throws Exception {
    return reply("Status", referenceField(reference));
  }

  private static String referenceField(String reference) {
    return "<PayLinkRef>" + reference + "</PayLinkRef>";
  }

  private static String confirmedReceipt(Element result) {
    assertEquals("CONFIRMED", child(result, "Result").getTextContent());
    String receipt = child(result, "Receipt").getTextContent();
    assertThat(receipt).isNotBlank();
    return receipt;
  }

  private static void assertOverBill(Element result) {
    assertEquals("REFUSED", child(result, "Result").getTextContent());
    assertEquals("OVER_BILL", child(result, "Code").getTextContent());
  }

  private Element reply(String operation, String fields) throws Exception {
    var response = postSoap(operation, fields);
    assertEquals(
        200, response.statusCode(), () -> "POST /soap " + operation + ": " + response.body());
    assertThat(response.headers().firstValue("Content-Type").orElse("")).startsWith("text/xml");

    var factory = DocumentBuilderFactory.newDefaultNSInstance();
    factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
    var document =
        factory.newDocumentBuilder().parse(new InputSource(new StringReader(response.body())));
    Element envelope = document.getDocumentElement();
    assertEquals(SOAP_ENVELOPE, envelope.getNamespaceURI());
    assertEquals("Envelope", envelope.getLocalName());
    Element body = child(envelope, "Body");
    assertEquals(SOAP_ENVELOPE, body.getNamespaceURI());
    return child(body, operation + "Response");
  }

  private static Element child(Element parent, String name) {
    Element element = DomUtils.getChildElementByTagName(parent, name);
    assertNotNull(element, () -> "Expected " + name + " inside " + parent.getTagName());
    return element;
  }

  private HttpResponse<String> postSoap(String operation, String fields) throws Exception {
    String xml =
        """
        <soap:Envelope xmlns:soap="%1$s">
          <soap:Body><%2$s>%3$s</%2$s></soap:Body>
        </soap:Envelope>
        """
            .formatted(SOAP_ENVELOPE, operation, fields);
    HttpRequest post =
        request("/soap")
            .header("Content-Type", "text/xml; charset=UTF-8")
            .POST(HttpRequest.BodyPublishers.ofString(xml))
            .build();
    return client.send(post, HttpResponse.BodyHandlers.ofString());
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
        .timeout(Duration.ofSeconds(10));
  }

  @Configuration(proxyBeanMethods = false)
  @EnableAutoConfiguration
  @ComponentScan("com.paylink.mock.aquaco.api")
  static class TestServer {}
}
