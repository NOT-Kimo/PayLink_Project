package com.paylink.biller.domain;

import static com.paylink.biller.domain.CatalogStore.Status.ACTIVE;

import com.paylink.biller.domain.CatalogAudit.Action;
import com.paylink.biller.domain.CatalogAudit.Actor;
import com.paylink.biller.domain.CatalogAudit.Change;
import com.paylink.biller.domain.CatalogStore.Biller;
import com.paylink.biller.domain.CatalogStore.CatalogEntry;
import com.paylink.biller.domain.CatalogStore.FieldType;
import com.paylink.biller.domain.CatalogStore.InputField;
import com.paylink.biller.domain.CatalogStore.ServiceDefinition;
import com.paylink.biller.domain.CatalogStore.Status;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional
public class CatalogAdministration {

  private static final String EGP = "EGP";

  private final CatalogStore store;
  private final ObjectProvider<CatalogAudit> auditProvider;

  CatalogAdministration(CatalogStore store, ObjectProvider<CatalogAudit> auditProvider) {
    this.store = store;
    this.auditProvider = auditProvider;
  }

  public Biller createBiller(String rawCode, String name, Actor actor) {
    String code = CatalogRules.code(rawCode);
    var biller =
        new Biller(UUID.randomUUID(), code, CatalogRules.text(name, 120, "Name"), code, ACTIVE);
    return save(actor, Action.BILLER_CREATED, null, biller, store::insert);
  }

  public Biller updateBiller(String billerCode, String name, Status status, Actor actor) {
    Biller before = lockBiller(billerCode);
    var after =
        new Biller(
            before.id(),
            before.code(),
            name == null ? before.name() : CatalogRules.text(name, 120, "Name"),
            before.integrationKey(),
            Objects.requireNonNullElse(status, before.status()));
    return save(actor, Action.BILLER_UPDATED, before, after, store::update);
  }

  public ServiceDefinition createService(
      String billerCode, String serviceCode, ServiceChange change, Actor actor) {
    Biller biller = lockBiller(billerCode);
    var service =
        new ServiceDefinition(
            UUID.randomUUID(),
            biller,
            CatalogRules.code(serviceCode),
            CatalogRules.text(change.name(), 120, "Name"),
            change.category() == null
                ? "OTHER"
                : CatalogRules.text(change.category(), 24, "Category"),
            Objects.requireNonNullElse(change.inquirySupported(), true),
            requireEgp(Objects.requireNonNullElse(change.currency(), EGP)),
            CatalogRules.amount(change.minAmount(), "Minimum amount"),
            CatalogRules.amount(change.maxAmount(), "Maximum amount"),
            ACTIVE,
            change.fields() == null ? List.of() : fieldDefinitions(change.fields()));
    validateBounds(service);
    return save(actor, Action.SERVICE_CREATED, null, service, store::insert);
  }

  public ServiceDefinition updateService(
      String billerCode, String serviceCode, ServiceChange change, Actor actor) {
    Biller biller = lockBiller(billerCode);
    ServiceDefinition before =
        store
            .findService(biller.code(), CatalogRules.code(serviceCode))
            .orElseThrow(
                () -> new CatalogException(CatalogException.Code.NOT_FOUND, "Service not found"));
    var after =
        new ServiceDefinition(
            before.id(),
            biller,
            before.code(),
            change.name() == null ? before.name() : CatalogRules.text(change.name(), 120, "Name"),
            change.category() == null
                ? before.category()
                : CatalogRules.text(change.category(), 24, "Category"),
            Objects.requireNonNullElse(change.inquirySupported(), before.inquirySupported()),
            requireEgp(Objects.requireNonNullElse(change.currency(), before.currency())),
            change.minAmount() == null
                ? before.minAmount()
                : CatalogRules.amount(change.minAmount(), "Minimum amount"),
            change.maxAmount() == null
                ? before.maxAmount()
                : CatalogRules.amount(change.maxAmount(), "Maximum amount"),
            Objects.requireNonNullElse(change.status(), before.status()),
            change.fields() == null ? before.fields() : fieldDefinitions(change.fields()));
    validateBounds(after);
    return save(actor, Action.SERVICE_UPDATED, before, after, store::update);
  }

  public record ServiceChange(
      String name,
      String category,
      Boolean inquirySupported,
      String currency,
      String minAmount,
      String maxAmount,
      Status status,
      List<FieldDraft> fields) {}

  public record FieldDraft(
      String fieldCode,
      String label,
      FieldType dataType,
      Boolean required,
      String validationPattern) {}

  private Biller lockBiller(String billerCode) {
    return store
        .lockBiller(CatalogRules.code(billerCode))
        .orElseThrow(
            () -> new CatalogException(CatalogException.Code.NOT_FOUND, "Biller not found"));
  }

  private static String requireEgp(String currency) {
    if (!EGP.equals(currency)) {
      throw new IllegalArgumentException("Service amounts must be in EGP");
    }
    return currency;
  }

  private static void validateBounds(ServiceDefinition service) {
    if (service.minAmount().compareTo(service.maxAmount()) > 0) {
      throw new IllegalArgumentException("Minimum amount must not exceed maximum amount");
    }
  }

  private static List<InputField> fieldDefinitions(List<FieldDraft> drafts) {
    List<InputField> fields = new ArrayList<>();
    var codes = new HashSet<String>();
    for (FieldDraft draft : drafts) {
      if (draft == null || draft.dataType() == null || draft.required() == null) {
        throw new IllegalArgumentException("Every field needs a data type and required flag");
      }
      String code = CatalogRules.fieldCode(draft.fieldCode());
      if (!codes.add(code)) {
        throw new IllegalArgumentException("Duplicate field code: " + code);
      }
      String pattern = draft.validationPattern();
      if (pattern != null) {
        validatePattern(pattern, code);
      }
      fields.add(
          new InputField(
              code,
              CatalogRules.text(draft.label(), 120, "Field label"),
              draft.dataType(),
              draft.required(),
              pattern));
    }
    return fields;
  }

  private static void validatePattern(String pattern, String fieldCode) {
    if (pattern.isBlank() || pattern.indexOf('\0') >= 0) {
      throw new IllegalArgumentException("Invalid validation pattern for " + fieldCode);
    }
    try {
      Pattern.compile(pattern);
    } catch (PatternSyntaxException invalid) {
      throw new IllegalArgumentException("Invalid validation pattern for " + fieldCode, invalid);
    }
  }

  private <T extends CatalogEntry> T save(
      Actor actor, Action action, T before, T after, Consumer<T> write) {
    CatalogAudit audit = auditProvider.getIfAvailable();
    if (audit == null) {
      throw new CatalogException(
          CatalogException.Code.CATALOG_AUDIT_UNAVAILABLE, "Catalog audit is not configured");
    }
    write.accept(after);
    audit.append(new Change(actor, action, before, after));
    return after;
  }
}
