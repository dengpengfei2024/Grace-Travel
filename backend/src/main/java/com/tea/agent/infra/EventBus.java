package com.tea.agent.infra;

import java.time.LocalDateTime;
import java.util.Map;

/** 领域事件总线：默认进程内，tea.mq.enabled=true 时切 RabbitMQ */
public interface EventBus {

    void publish(String type, Map<String, Object> payload);

    final class EventTypes {
        public static final String POLICY_EXTRACT = "policy.extract";
        public static final String POLICY_PUBLISHED = "policy.published";
        public static final String TRIP_APPROVED = "trip.approved";
        public static final String BOOKING_CREATED = "booking.created";
        public static final String BOOKING_PAID = "booking.paid";
        public static final String BOOKING_TIMEOUT = "booking.timeout";
        public static final String BOOKING_COMPENSATE = "booking.compensate";
        public static final String EXPENSE_GENERATED = "expense.generated";
        public static final String INVOICE_VERIFIED = "invoice.verified";
        public static final String AGENT_RUN_FINISHED = "agent.run.finished";
        public static final String OPINION_CREATED = "opinion.created";
        public static final String OPINION_REPLIED = "opinion.replied";
        public static final String OPINION_MENTION = "opinion.mention";
        public static final String APPROVAL_DECIDED = "approval.decided";
        public static final String APPROVAL_URGED = "approval.urged";
        public static final String APPROVAL_SLA_WARNING = "approval.sla.warning";
        public static final String APPROVAL_SLA_BREACH = "approval.sla.breach";
        public static final String APPROVAL_AUTO_DECIDED = "approval.auto_decided";
        public static final String SUPPLEMENT_REQUESTED = "supplement.requested";
        public static final String SUPPLEMENT_SUBMITTED = "supplement.submitted";
        public static final String SUPPLEMENT_EXPIRED = "supplement.expired";
        public static final String DRAFT_EXPIRED = "draft.expired";
        public static final String DELEGATION_EXPIRED = "delegation.expired";

        private EventTypes() {
        }
    }

    record Event(String type, Map<String, Object> payload, LocalDateTime at) {
    }
}