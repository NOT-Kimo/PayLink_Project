package com.paylink.wallet.infrastructure;

import com.paylink.wallet.domain.PushTokenStore;
import jakarta.persistence.EntityManager;
import java.util.UUID;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
class JpaPushTokenStore implements PushTokenStore {

  private final EntityManager entities;

  JpaPushTokenStore(EntityManager entities) {
    this.entities = entities;
  }

  @Override
  @Transactional
  public boolean updateCustomerPushToken(UUID accountId, String pushToken) {
    int updated =
        entities
            .createNativeQuery(
                """
                UPDATE accounts
                SET push_token = :pushToken,
                    updated_at = CURRENT_TIMESTAMP
                WHERE id = :id AND account_type = 'CUSTOMER'
                """)
            .setParameter("pushToken", pushToken)
            .setParameter("id", accountId)
            .executeUpdate();
    return updated == 1;
  }
}
