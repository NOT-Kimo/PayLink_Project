package com.paylink.fee.infrastructure;

import com.paylink.fee.domain.FeeRule;
import com.paylink.fee.domain.FeeRuleAudit.State;
import com.paylink.fee.domain.FeeRuleCatalog;
import com.paylink.fee.domain.FeeRuleDefinition;
import com.paylink.fee.domain.FeeRuleStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.NoSuchElementException;
import java.util.Optional;
import java.util.UUID;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.springframework.transaction.annotation.Transactional;

/** Reads a rule and its tiers in one PostgreSQL statement/snapshot. */
public class JpaFeeRuleStore implements FeeRuleStore {
  private static final String SELECT =
      """
      SELECT r.id, r.service_id, r.biller_id, r.name, r.rule_type, r.enabled,
             r.fixed_amount, r.percentage_rate, r.minimum_fee, r.effective_from, r.effective_to,
             t.lower_bound, t.upper_bound, t.fee_amount
      FROM fee_rules r LEFT JOIN fee_tiers t ON t.fee_rule_id = r.id
      WHERE """;
  private static final String ACTIVE =
      "r.enabled AND r.effective_from <= :at AND (r.effective_to IS NULL OR :at < r.effective_to)";
  private static final String INSERT =
      """
      INSERT INTO fee_rules (id, service_id, biller_id, name, rule_type, enabled, fixed_amount,
                             percentage_rate, minimum_fee, effective_from, effective_to)
      VALUES (:id, :service, :biller, :name, :type, :enabled, :amount, :rate, :minimum, :start, :end)
      """;
  private static final String UPDATE =
      """
      UPDATE fee_rules SET service_id=:service, biller_id=:biller, name=:name, rule_type=:type,
          enabled=:enabled, fixed_amount=:amount, percentage_rate=:rate, minimum_fee=:minimum,
          effective_from=:start, effective_to=:end WHERE id=:id
      """;

  private final EntityManager entityManager;
  private final FeeRuleCatalog catalog;

  public JpaFeeRuleStore(EntityManager entityManager, FeeRuleCatalog catalog) {
    this.entityManager = entityManager;
    this.catalog = catalog;
  }

  @Override
  @Transactional(readOnly = true)
  public List<FeeRule> findCandidates(UUID serviceId, String billerCode, Instant pricedAt) {
    var service =
        catalog
            .findService(serviceId)
            .orElseThrow(() -> new NoSuchElementException("Service not found"));
    if (!service.billerCode().equals(billerCode)) {
      throw new IllegalArgumentException("Service does not belong to the specified biller");
    }
    var query =
        select(ACTIVE + " AND (r.service_id=:service OR r.biller_id=:biller)")
            .setParameter("at", pricedAt.truncatedTo(ChronoUnit.MICROS))
            .setParameter("service", serviceId)
            .setParameter("biller", service.billerId());
    return states(query).stream().map(State::rule).toList();
  }

  @Override
  public List<State> effectiveAt(Instant instant) {
    return states(select(ACTIVE).setParameter("at", instant.truncatedTo(ChronoUnit.MICROS)));
  }

  @Override
  public Optional<State> lock(UUID id) {
    // Re-read the committed rule and tiers after acquiring the lock; concurrent PATCHes compose.
    if (entityManager
        .createNativeQuery("SELECT id FROM fee_rules WHERE id=:id FOR UPDATE")
        .setParameter("id", id)
        .getResultList()
        .isEmpty()) {
      return Optional.empty();
    }
    return states(select("r.id=:id").setParameter("id", id)).stream().findFirst();
  }

  private NativeQuery<Tuple> select(String predicate) {
    return session()
        .createNativeQuery(SELECT + " " + predicate + " ORDER BY r.id, t.lower_bound", Tuple.class);
  }

  private static List<State> states(NativeQuery<Tuple> query) {
    var grouped = new LinkedHashMap<UUID, List<Tuple>>();
    for (Tuple row : query.getResultList()) {
      grouped.computeIfAbsent(row.get("id", UUID.class), ignored -> new ArrayList<>()).add(row);
    }
    return grouped.values().stream().map(JpaFeeRuleStore::state).toList();
  }

  private static State state(List<Tuple> rows) {
    Tuple r = rows.getFirst();
    var type = FeeRuleDefinition.Type.valueOf(r.get("rule_type", String.class));
    var tiers =
        type == FeeRuleDefinition.Type.TIERED
            ? rows.stream()
                .map(
                    t ->
                        new FeeRuleDefinition.Tier(
                            decimal(t, "lower_bound"),
                            decimal(t, "upper_bound"),
                            decimal(t, "fee_amount")))
                .toList()
            : null;
    var definition =
        new FeeRuleDefinition(
            type,
            r.get("service_id", UUID.class),
            r.get("biller_id", UUID.class),
            r.get("name", String.class),
            decimal(r, "fixed_amount"),
            decimal(r, "percentage_rate"),
            decimal(r, "minimum_fee"),
            tiers,
            instant(r.get("effective_from")),
            instant(r.get("effective_to")),
            r.get("enabled", Boolean.class));
    return definition.toState(r.get("id", UUID.class));
  }

  private static String decimal(Tuple row, String column) {
    BigDecimal value = row.get(column, BigDecimal.class);
    return value == null ? null : value.toPlainString();
  }

  private static Instant instant(Object timestamp) {
    return switch (timestamp) {
      case null -> null;
      case Instant value -> value;
      case OffsetDateTime value -> value.toInstant();
      case Timestamp value -> value.toInstant();
      default -> throw new IllegalStateException("Unsupported database timestamp type");
    };
  }

  @Override
  public void insert(State state) {
    write(state, INSERT);
  }

  @Override
  public void replace(State state) {
    session()
        .createNativeMutationQuery("DELETE FROM fee_tiers WHERE fee_rule_id=:id")
        .setParameter("id", state.rule().id())
        .executeUpdate();
    write(state, UPDATE);
  }

  private void write(State state, String sql) {
    UUID id = state.rule().id();
    var data = FeeRuleDefinition.from(state);
    session()
        .createNativeMutationQuery(sql)
        .setParameter("id", id)
        .setParameter("service", data.serviceId(), UUID.class)
        .setParameter("biller", data.billerId(), UUID.class)
        .setParameter("name", data.name(), String.class)
        .setParameter("type", data.type().name())
        .setParameter("enabled", data.enabled())
        .setParameter("amount", number(data.amount()), BigDecimal.class)
        .setParameter("rate", number(data.rate()), BigDecimal.class)
        .setParameter("minimum", number(data.minFee()), BigDecimal.class)
        .setParameter("start", data.effectiveFrom())
        .setParameter("end", data.effectiveTo(), Instant.class)
        .executeUpdate();
    if (data.tiers() != null) {
      for (var tier : data.tiers()) {
        session()
            .createNativeMutationQuery(
                """
            INSERT INTO fee_tiers (fee_rule_id, lower_bound, upper_bound, fee_amount)
            VALUES (:id, :lower, :upper, :fee)
            """)
            .setParameter("id", id)
            .setParameter("lower", number(tier.lowerBound()))
            .setParameter("upper", number(tier.upperBound()), BigDecimal.class)
            .setParameter("fee", number(tier.fee()))
            .executeUpdate();
      }
    }
  }

  private static BigDecimal number(String value) {
    return value == null ? null : new BigDecimal(value);
  }

  private Session session() {
    return entityManager.unwrap(Session.class);
  }
}
