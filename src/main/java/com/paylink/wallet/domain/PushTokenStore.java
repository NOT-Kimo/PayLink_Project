package com.paylink.wallet.domain;

import java.util.UUID;

public interface PushTokenStore {

  boolean updateCustomerPushToken(UUID accountId, String pushToken);
}
