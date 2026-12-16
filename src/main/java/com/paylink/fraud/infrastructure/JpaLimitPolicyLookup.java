package com.paylink.fraud.infrastructure;

import com.paylink.fraud.domain.FraudRuleChain.LimitPolicy;
import com.paylink.fraud.domain.FraudRuleChain.PolicyLookup;
import com.paylink.fraud.domain.FraudRuleChain.VerificationLevel;
import jakarta.persistence.EntityManager;
import jakarta.persistence.Tuple;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Optional;
import org.hibernate.Session;
import org.hibernate.query.NativeQuery;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

/** Reads the currently effective {@code limit_policies} row for a verification level. */
@Repository
class JpaLimitPolicyLookup implements PolicyLookup {

  private final EntityManager entities;
  private final Clock clock;

  JpaLimitPolicyLookup(EntityManager entities, Optional<Clock> clock) {
    this.entities = entities;
    this.clock = clock.orElseGet(Clock::systemUTC);
  }

  @Override
  @Transactional(readOnly = true)
  public Optional<LimitPolicy> forLevel(VerificationLevel level) {
    Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
    NativeQuery<Tuple> query =
        session()
            .createNativeQuery(
                """
                SELECT min_payment, max_payment, daily_payment_limit, velocity_max_payments,
                       velocity_window_seconds, velocity_block_seconds
                FROM limit_policies
                WHERE verification_level = :level
                  AND effective_from <= :now
                  AND (effective_to IS NULL OR :now < effective_to)
                ORDER BY effective_from DESC
                LIMIT 1
                """,
                Tuple.class);
    query.setParameter("level", level.name());
    query.setParameter("now", now);
    return query
        .getResultStream()
        .findFirst()
        .map(
            row ->
                new LimitPolicy(
                    row.get("min_payment", BigDecimal.class),
                    row.get("max_payment", BigDecimal.class),
                    row.get("daily_payment_limit", BigDecimal.class),
                    row.get("velocity_max_payments", Integer.class),
                    Duration.ofSeconds(row.get("velocity_window_seconds", Integer.class)),
                    Duration.ofSeconds(row.get("velocity_block_seconds", Integer.class))));
  }

  private Session session() {
    return entities.unwrap(Session.class);
  }
}
