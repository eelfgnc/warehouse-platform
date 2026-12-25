package com.wfp.activity.notification;

import com.wfp.activity.common.inbox.IdempotentConsumer;
import com.wfp.activity.common.inbox.IncomingEvent;
import com.wfp.activity.common.inbox.NonRetryableEventException;
import com.wfp.activity.common.util.Ids;
import java.time.Clock;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

/**
 * Creates the notifications of a consumed event (UC-ACTIVITY-004 and 005 main flow). Each consumed topic has exactly one
 * listener, which only says what an event of its topic turns into; inbox, text and insert are the same for all.
 */
@Component
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class EventNotifications {

    private final IdempotentConsumer inbox;
    private final NotificationTexts texts;
    private final NotificationRepository repository;
    private final Clock clock;

    /**
     * @param draftOf empty for an event that notifies nobody (another type, condition not met): it is acknowledged
     *                without an inbox row
     */
    void consume(String topic, String json, Function<IncomingEvent, Optional<NotificationDraft>> draftOf) {
        consumeAll(topic, json, draftOf.andThen(draft -> draft.map(List::of)));
    }

    /**
     * For a topic where an event can have other than one notification.
     *
     * @param draftsOf empty for an ignored event (no inbox row); an empty list records the event in the inbox
     *                 without notifying anybody
     */
    void consumeAll(String topic, String json, Function<IncomingEvent, Optional<List<NotificationDraft>>> draftsOf) {
        inbox.handlePrepared(topic, json, draftsOf,
                (event, drafts) -> drafts.forEach(draft -> store(event, draft)));
    }

    /** Stores one notification of an event; the caller has put the event in the inbox in the same transaction. */
    void store(IncomingEvent event, NotificationDraft draft) {
        String title = texts.title(draft);
        String body = texts.body(draft);
        if (title.indexOf('\0') >= 0 || body.indexOf('\0') >= 0) {
            throw new NonRetryableEventException("U+0000 in a text field of event " + event.id());
        }
        // The dedup key still holds when the inbox row has been purged (A3).
        repository.insertIfAbsent(Ids.newId(), event.id() + ":" + draft.type(), draft, title, body, event.id(),
                event.type(), clock.instant());
    }
}
