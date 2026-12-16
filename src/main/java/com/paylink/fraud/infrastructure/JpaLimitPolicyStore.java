package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import com.paylink.fraud.domain.LimitPolicyStore;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.Optional;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;

/** JPA-backed effective limit-policy revisions, closing the previous row on replace. */
final class JpaLimitPolicyStore implements LimitPolicyStore {

  private static final String COLUMNS =
      "id, verification_level, min_payment, max_payment, daily_payment_limit,"
          + " velocity_max_payments, velocity_window_seconds, velocity_block_seconds,"
          + " effective_from";
  private static final String EFFECTIVE =
      "effective_from <= :at AND (effective_to IS NULL OR :at < effective_to)";

  private final EntityManager entities;

  JpaLimitPolicyStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  public List<State> effectiveAt(Instant at) {
    return select("", false).setParameter("at", at).getResultList().stream()
        .map(JpaLimitPolicyStore::state)
        .toList();
  }

  @Override
  public Optional<State> lockEffective(VerificationLevel level, Instant at) {
    return select("AND verification_level = :level", true)
        .setParameter("at", at)
        .setParameter("level", level.name())
        .getResultStream()
        .findFirst()
        .map(JpaLimitPolicyStore::state);
  }

  @Override
  public void replaceEffective(State before, State after) {
    session()
        .createNativeMutationQuery("UPDATE limit_policies SET effective_to = :at WHERE id = :id")
        .setParameter("at", after.effectiveFrom())
        .setParameter("id", before.id())
        .executeUpdate();

    LimitPolicy policy = after.policy();
    session()
        .createNativeMutationQuery(
            """
            INSERT INTO limit_policies (id, verification_level, min_payment, max_payment,
                daily_payment_limit, velocity_max_payments, velocity_window_seconds,
                velocity_block_seconds, effective_from, effective_to)
            VALUES (:id, :level, :min, :max, :daily, :attempts, :windowSeconds,
                :blockSeconds, :from, NULL)
            """)
        .setParameter("id", after.id())
        .setParameter("level", after.level().name())
        .setParameter("min", policy.singleMinimum())
        .setParameter("max", policy.singleMaximum())
        .setParameter("daily", policy.dailyLimit())
        .setParameter("attempts", policy.velocityMaxAttempts())
        .setParameter("windowSeconds", policy.velocityWindow().toSeconds())
        .setParameter("blockSeconds", policy.velocityBlockDuration().toSeconds())
        .setParameter("from", after.effectiveFrom())
        .executeUpdate();
  }

  private NativeQuery<Tuple> select(String extraPredicate, boolean lock) {
    String sql =
        "SELECT "
            + COLUMNS
            + " FROM limit_policies WHERE "
            + EFFECTIVE
            + " "
            + extraPredicate
            + " ORDER BY verification_level ASC, effective_from DESC"
            + (lock ? " FOR UPDATE LIMIT 1" : "");
    return session().createNativeQuery(sql, Tuple.class);
  }

  private static State state(Tuple row) {
    return new State(
        row.get("id", java.util.UUID.class),
        VerificationLevel.valueOf(row.get("verification_level", String.class)),
        new LimitPolicy(
            row.get("min_payment", BigDecimal.class),
            row.get("max_payment", BigDecimal.class),
            row.get("daily_payment_limit", BigDecimal.class),
            row.get("velocity_max_payments", Integer.class),
            Duration.ofSeconds(row.get("velocity_window_seconds", Integer.class)),
            Duration.ofSeconds(row.get("velocity_block_seconds", Integer.class))),
        instant(row.get("effective_from")));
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

  private Session session() {
    return entities.unwrap(Session.class);
  }
}
