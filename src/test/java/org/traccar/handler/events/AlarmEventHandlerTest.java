package org.traccar.handler.events;

import org.junit.jupiter.api.Test;
import org.traccar.BaseTest;
import org.traccar.config.Config;
import org.traccar.model.Event;
import org.traccar.model.Position;
import org.traccar.session.cache.CacheManager;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;

public class AlarmEventHandlerTest extends BaseTest {

    @Test
    public void testAlarmEventHandler() {

        AlarmEventHandler alarmEventHandler = new AlarmEventHandler(new Config(), mock(CacheManager.class));

        Position position = new Position();
        position.addAlarm(Position.ALARM_GENERAL);
        List<Event> events = new ArrayList<>();
        alarmEventHandler.analyzePosition(position, events::add);
        assertFalse(events.isEmpty());
        Event event = events.iterator().next();
        assertEquals(Event.TYPE_ALARM, event.getType());

    }

    @Test
    public void testCreateUnpositionedLockEvent() {

        AlarmEventHandler alarmEventHandler = new AlarmEventHandler(new Config(), mock(CacheManager.class));
        Position position = new Position();
        position.setDeviceId(123);
        position.addAlarm(Position.ALARM_LOCK);

        Event event = alarmEventHandler.createUnpositionedEvent(position, Position.ALARM_LOCK);

        assertNotNull(event);
        assertEquals(Event.TYPE_ALARM, event.getType());
        assertEquals(123, event.getDeviceId());
        assertEquals(0, event.getPositionId());
        assertEquals(Position.ALARM_LOCK, event.getAttributes().get(Position.KEY_ALARM));
        assertNotNull(event.getEventTime());
    }

    @Test
    public void testCreateUnpositionedUnlockEvent() {

        AlarmEventHandler alarmEventHandler = new AlarmEventHandler(new Config(), mock(CacheManager.class));
        Position position = new Position();
        position.setDeviceId(123);
        position.addAlarm(Position.ALARM_UNLOCK);

        Event event = alarmEventHandler.createUnpositionedEvent(position, Position.ALARM_UNLOCK);

        assertNotNull(event);
        assertEquals(Position.ALARM_UNLOCK, event.getAttributes().get(Position.KEY_ALARM));
    }

    @Test
    public void testDoNotCreateUnlockEventForOtherAlarms() {

        AlarmEventHandler alarmEventHandler = new AlarmEventHandler(new Config(), mock(CacheManager.class));
        Position position = new Position();
        position.addAlarm(Position.ALARM_GENERAL);

        assertNull(alarmEventHandler.createUnpositionedEvent(position, Position.ALARM_UNLOCK));
    }

}
