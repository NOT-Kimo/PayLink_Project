package com.paylink.notification.domain;

/** Snapshot of a rendered notification. SMS has no subject; email and push use the subject. */
public record RenderedNotification(String subject, String body) {}
