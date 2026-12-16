package com.paylink.integration.api;

public interface BillerPort {

  BillerInquiryResult inquire(BillerInquiry request);

  BillerResult submit(BillerSubmission request);

  BillerResult queryStatus(BillerStatusQuery request);
}
