package org.traccar.handler.events;

import org.junit.jupiter.api.Test;
import org.traccar.BaseTest;
import org.traccar.model.Event;
import org.traccar.model.Position;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

public class CommandResultEventHandlerTest extends BaseTest {

    @Test
    public void testCommandResultEventHandler() throws Exception {

        CommandResultEventHandler commandResultEventHandler = new CommandResultEventHandler();

        Position position = new Position();
        position.set(Position.KEY_RESULT, "Test Result");
        List<Event> events = new ArrayList<>();
        commandResultEventHandler.analyzePosition(position, events::add);
        assertFalse(events.isEmpty());
        Event event = events.iterator().next();
        assertEquals(Event.TYPE_COMMAND_RESULT, event.getType());
    }

    @Test
    public void testUnpositionedCommandResultEvent() {

        CommandResultEventHandler handler = new CommandResultEventHandler();
        Position position = new Position();
        position.setDeviceId(123);
        position.set(Position.KEY_RESULT, "0");
        position.set(Position.KEY_LOCK, true);

        Event event = handler.createUnpositionedEvent(position);

        assertNotNull(event);
        assertEquals(Event.TYPE_COMMAND_RESULT, event.getType());
        assertEquals(123, event.getDeviceId());
        assertEquals(0, event.getPositionId());
        assertEquals("0", event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, event.getAttributes().get(Position.KEY_LOCK));
        assertNotNull(event.getEventTime());
    }

    @Test
    public void testNoUnpositionedEventWithoutCommandResult() {

        CommandResultEventHandler handler = new CommandResultEventHandler();

        assertNull(handler.createUnpositionedEvent(new Position()));
    }

}
