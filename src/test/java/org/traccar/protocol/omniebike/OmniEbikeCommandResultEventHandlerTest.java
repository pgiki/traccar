package org.traccar.protocol.omniebike;

import io.netty.channel.embedded.EmbeddedChannel;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.traccar.NetworkMessage;
import org.traccar.Protocol;
import org.traccar.ProtocolTest;
import org.traccar.database.NotificationManager;
import org.traccar.model.Event;
import org.traccar.model.Position;
import org.traccar.protocol.OmniEbikeProtocolDecoder;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

public class OmniEbikeCommandResultEventHandlerTest extends ProtocolTest {

    private Position omniPosition() {
        Position position = new Position();
        position.setProtocol("omniebike");
        position.setDeviceId(2);
        return position;
    }

    @SuppressWarnings("unchecked")
    private Event onlyEvent(NotificationManager notificationManager, Position position, int times) {
        var captor = ArgumentCaptor.forClass(Map.class);
        verify(notificationManager, times(times)).updateEvents(captor.capture());
        var invocations = captor.getAllValues();
        Map<Event, Position> events = invocations.get(invocations.size() - 1);
        assertEquals(1, events.size());
        Event event = events.keySet().iterator().next();
        assertSame(position, events.get(event));
        return event;
    }

    private Position writeInbound(EmbeddedChannel channel, Position position) {
        channel.writeInbound(position);
        return channel.readInbound();
    }

    @Test
    public void testS7EchoCreatesCommandResultEventWithEchoAttributes() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set(Position.KEY_RESULT, "0");
        position.set("headlight", 2);
        position.set("speedMode", 1);
        position.set(Position.KEY_THROTTLE, 0);
        position.set("taillight", 1);
        position.set(Position.KEY_BATTERY_LEVEL, 84);

        Position forwarded = writeInbound(channel, position);
        channel.finishAndReleaseAll();

        assertSame(position, forwarded);
        Event event = onlyEvent(notificationManager, position, 1);
        assertEquals(Event.TYPE_COMMAND_RESULT, event.getType());
        assertEquals(2, event.getDeviceId());
        assertNotNull(event.getEventTime());
        assertEquals("0", event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(2, event.getAttributes().get("headlight"));
        assertEquals(1, event.getAttributes().get("speedMode"));
        assertEquals(0, event.getAttributes().get(Position.KEY_THROTTLE));
        assertEquals(1, event.getAttributes().get("taillight"));
        assertNull(event.getAttributes().get(Position.KEY_BATTERY_LEVEL));
        assertEquals(5, event.getAttributes().size());
        assertNull(position.getAttributes().get(Position.KEY_RESULT));
    }

    @Test
    public void testS4EchoCreatesCommandResultEventWithEchoAttributes() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set(Position.KEY_RESULT, "0");
        position.set("speedMeterMph", 1);
        position.set("cruiseControl", 1);
        position.set("startMode", 0);
        position.set("speedModeBtn", 0);
        position.set("headlightBtn", 1);
        position.set("lowSpeedLimit", 20);
        position.set("midSpeedLimit", 25);
        position.set("highSpeedLimit", 30);
        position.set(Position.KEY_SPEED_LIMIT, 16.2);

        writeInbound(channel, position);
        channel.finishAndReleaseAll();

        Event event = onlyEvent(notificationManager, position, 1);
        assertEquals("0", event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(1, event.getAttributes().get("speedMeterMph"));
        assertEquals(1, event.getAttributes().get("cruiseControl"));
        assertEquals(0, event.getAttributes().get("startMode"));
        assertEquals(0, event.getAttributes().get("speedModeBtn"));
        assertEquals(1, event.getAttributes().get("headlightBtn"));
        assertEquals(20, event.getAttributes().get("lowSpeedLimit"));
        assertEquals(25, event.getAttributes().get("midSpeedLimit"));
        assertEquals(30, event.getAttributes().get("highSpeedLimit"));
        assertNull(event.getAttributes().get(Position.KEY_SPEED_LIMIT));
        assertEquals(9, event.getAttributes().size());
        assertNull(position.getAttributes().get(Position.KEY_RESULT));
    }

    @Test
    public void testAudioAndExternalEchoAttributesCopied() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set(Position.KEY_RESULT, "0");
        position.set("audioAlertCode", 3);
        position.set("externalDeviceOp", 2);
        position.set("externalDeviceResult", 0);

        writeInbound(channel, position);
        channel.finishAndReleaseAll();

        Event event = onlyEvent(notificationManager, position, 1);
        assertEquals("0", event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(3, event.getAttributes().get("audioAlertCode"));
        assertEquals(2, event.getAttributes().get("externalDeviceOp"));
        assertEquals(0, event.getAttributes().get("externalDeviceResult"));
        assertEquals(4, event.getAttributes().size());
    }

    @Test
    public void testResultAndLockOnlyWithoutEchoAttributes() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set(Position.KEY_RESULT, "0");
        position.set(Position.KEY_LOCK, true);
        position.set(Position.KEY_BATTERY_LEVEL, 50);

        writeInbound(channel, position);
        channel.finishAndReleaseAll();

        Event event = onlyEvent(notificationManager, position, 1);
        assertEquals("0", event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, event.getAttributes().get(Position.KEY_LOCK));
        assertEquals(2, event.getAttributes().size());
        assertNull(position.getAttributes().get(Position.KEY_RESULT));
    }

    @Test
    public void testNoResultPassesThroughWithoutEvent() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set("headlight", 2);

        Position forwarded = writeInbound(channel, position);
        channel.finishAndReleaseAll();

        assertSame(position, forwarded);
        assertEquals(2, position.getAttributes().get("headlight"));
        verifyNoInteractions(notificationManager);
    }

    @Test
    public void testNonPositionMessagePassesThrough() {

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        channel.writeInbound("message");
        Object forwarded = channel.readInbound();
        channel.finishAndReleaseAll();

        assertEquals("message", forwarded);
        verifyNoInteractions(notificationManager);
    }

    @Test
    public void testFailureStillForwardsPositionWithResult() {

        var notificationManager = mock(NotificationManager.class);
        doThrow(new RuntimeException("storage down")).when(notificationManager).updateEvents(anyMap());
        var channel = new EmbeddedChannel(new OmniEbikeCommandResultEventHandler(notificationManager));

        Position position = omniPosition();
        position.set(Position.KEY_RESULT, "0");
        position.set("headlight", 2);

        Position forwarded = writeInbound(channel, position);
        channel.finishAndReleaseAll();

        assertSame(position, forwarded);
        assertEquals("0", position.getAttributes().get(Position.KEY_RESULT));
    }

    @Test
    public void testDecodedEchoPositionsCreateEvents() throws Exception {

        var protocol = mock(Protocol.class);
        when(protocol.getName()).thenReturn("omniebike");
        var decoder = inject(new OmniEbikeProtocolDecoder(protocol));

        var notificationManager = mock(NotificationManager.class);
        var channel = new EmbeddedChannel(decoder, new OmniEbikeCommandResultEventHandler(notificationManager));

        channel.writeInbound(new NetworkMessage(text("*SCOR,OM,123456789123456,Q0,412,80,28#"), null));
        assertNotNull(channel.readInbound());

        channel.writeInbound(new NetworkMessage(text("*SCOR,OM,123456789123456,S7,2,1,0,1#"), null));
        Position s7 = channel.readInbound();
        assertNotNull(s7);
        assertEquals("omniebike", s7.getProtocol());

        Event s7Event = onlyEvent(notificationManager, s7, 1);
        assertEquals("0", s7Event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(2, s7Event.getAttributes().get("headlight"));
        assertEquals(1, s7Event.getAttributes().get("speedMode"));
        assertEquals(0, s7Event.getAttributes().get(Position.KEY_THROTTLE));
        assertEquals(1, s7Event.getAttributes().get("taillight"));
        assertNull(s7Event.getAttributes().get(Position.KEY_BATTERY_LEVEL));

        channel.writeInbound(new NetworkMessage(text("*SCOR,OM,123456789123456,S4,1,1,0,0,1,20,25,30#"), null));
        Position s4 = channel.readInbound();
        assertNotNull(s4);
        channel.finishAndReleaseAll();

        Event s4Event = onlyEvent(notificationManager, s4, 2);
        assertEquals("0", s4Event.getAttributes().get(Position.KEY_RESULT));
        assertEquals(1, s4Event.getAttributes().get("speedMeterMph"));
        assertEquals(30, s4Event.getAttributes().get("highSpeedLimit"));
    }

}
