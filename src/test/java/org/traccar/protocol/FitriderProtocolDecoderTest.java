package org.traccar.protocol;

import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttQoS;
import io.netty.buffer.Unpooled;
import org.junit.jupiter.api.Test;
import org.traccar.Protocol;
import org.traccar.ProtocolTest;
import org.traccar.config.Config;
import org.traccar.config.Keys;
import org.traccar.model.Command;
import org.traccar.model.Position;

import java.nio.charset.StandardCharsets;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

public class FitriderProtocolDecoderTest extends ProtocolTest {

    private static class TestDecoder extends FitriderProtocolDecoder {

        TestDecoder() {
            super(null);
        }

        TestDecoder(Protocol protocol) {
            super(protocol);
        }

        Object decodeMessage(Object message) throws Exception {
            return decode(null, null, message);
        }

        boolean authenticateMessage(io.netty.handler.codec.mqtt.MqttConnectMessage message) {
            return authenticate(message);
        }

    }

    @Test
    public void testAuthentication() throws Exception {

        Protocol protocol = mock(Protocol.class);
        when(protocol.getName()).thenReturn("fitrider");
        var decoder = inject(new TestDecoder(protocol));

        Config config = new Config();
        config.setString(Keys.PROTOCOL_USERNAME.withPrefix("fitrider"), "tracker-user");
        config.setString(Keys.PROTOCOL_PASSWORD.withPrefix("fitrider"), "tracker-password");
        decoder.setConfig(config);

        assertTrue(decoder.authenticateMessage(MqttMessageBuilders.connect()
                .clientId("vehicle-123")
                .username("tracker-user")
                .password("tracker-password".getBytes(StandardCharsets.UTF_8))
                .build()));
        assertFalse(decoder.authenticateMessage(MqttMessageBuilders.connect()
                .clientId("vehicle-123")
                .username("wrong-user")
                .password("wrong-password".getBytes(StandardCharsets.UTF_8))
                .build()));

    }

    @Test
    public void testMalformedMessage() throws Exception {

        var decoder = inject(new TestDecoder());

        // Invalid PUBLISH QoS (3) makes Netty emit a message with a null fixed header
        var nettyChannel = new io.netty.channel.embedded.EmbeddedChannel(
                new io.netty.handler.codec.mqtt.MqttDecoder());
        nettyChannel.writeInbound(Unpooled.wrappedBuffer(new byte[]{0x36, 0x00}));
        Object invalid = nettyChannel.readInbound();
        nettyChannel.finishAndReleaseAll();

        assertTrue(invalid instanceof io.netty.handler.codec.mqtt.MqttMessage);
        assertNull(((io.netty.handler.codec.mqtt.MqttMessage) invalid).fixedHeader());
        assertNull(decoder.decodeMessage(invalid));

    }

    private static io.netty.handler.codec.mqtt.MqttPublishMessage publish(String payload) {
        return MqttMessageBuilders.publish()
                .topicName("bike")
                .qos(MqttQoS.AT_LEAST_ONCE)
                .messageId(1)
                .payload(Unpooled.copiedBuffer(payload, StandardCharsets.UTF_8))
                .build();
    }

    @Test
    public void testDecode() throws Exception {

        var decoder = inject(new TestDecoder());

        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());
        verifyPosition(decoder, publish(
                "{\"a\":19,\"i\":\"vehicle-123\",\"g\":\"30.343145,120.107048,0,0\",\"t\":1697040000}"),
                position("2023-10-11 16:00:00.000", true, 30.343145, 120.107048));

        verifyNull(decoder, publish(
                "{\"a\":19,\"g\":\"3020.5887,12006.4229,0,0\",\"t\":1697040000}"));

    }

    @Test
    public void testCurlyQuotes() throws Exception {

        var decoder = inject(new TestDecoder());

        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());
        verifyPosition(decoder, publish(
                "{\u201Ca\u201D:19,\u201Ci\u201D:\u201Cvehicle-123\u201D,"
                        + "\u201Cg\u201D:\u201C30.343145,120.107048,0,0\u201D,\u201Ct\u201D:1697040000}"),
                position("2023-10-11 16:00:00.000", true, 30.343145, 120.107048));

    }

    @Test
    public void testStatus() throws Exception {

        var decoder = inject(new TestDecoder());

        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());

        Position position = (Position) decoder.decodeMessage(publish(
                "{\"a\":27,\"i\":\"vehicle-123\",\"b\":87,\"c\":0,\"s\":1,\"r\":37.5,\"v\":25,\"x\":1}"));
        assertEquals(87, position.getAttributes().get(Position.KEY_BATTERY_LEVEL));
        assertEquals(37.5, position.getAttributes().get(Position.KEY_BATTERY));
        assertEquals(true, position.getAttributes().get(Position.KEY_IGNITION));
        assertEquals(true, position.getAttributes().get("stationAttached"));
        assertEquals(Position.ALARM_FALL_DOWN, position.getAttributes().get(Position.KEY_ALARM));

    }

    @Test
    public void testRollingCounterAndTelemetryCache() throws Exception {

        var decoder = inject(new TestDecoder());

        verifyNull(decoder, MqttMessageBuilders.connect().clientId("E00034").build());

        Position status = (Position) decoder.decodeMessage(publish(
                "{\"a\":27,\"i\":\"E00034\",\"b\":53,\"c\":1,\"s\":0,\"r\":47.3,\"v\":25,\"x\":0}"));
        assertEquals(53, status.getAttributes().get(Position.KEY_BATTERY_LEVEL));
        assertEquals(47.3, status.getAttributes().get(Position.KEY_BATTERY));

        long before = System.currentTimeMillis() - 5000;
        Position location = (Position) decoder.decodeMessage(publish(
                "{\"a\":19,\"i\":\"E00034\",\"g\":\"-6.78651,39.25976,0,0\",\"t\":454}"));
        assertTrue(location.getValid());
        assertEquals(-6.78651, location.getLatitude(), 0.00001);
        assertEquals(39.25976, location.getLongitude(), 0.00001);
        assertTrue(location.getFixTime().getTime() >= before);
        assertEquals(454, location.getAttributes().get(Position.KEY_INDEX));
        assertEquals(53, location.getAttributes().get(Position.KEY_BATTERY_LEVEL));
        assertEquals(47.3, location.getAttributes().get(Position.KEY_BATTERY));
        assertEquals(false, location.getAttributes().get(Position.KEY_IGNITION));

        Position event = (Position) decoder.decodeMessage(publish(
                "{\"a\":57,\"i\":\"E00034\",\"s\":1}"));
        assertEquals(Position.ALARM_VIBRATION, event.getAttributes().get(Position.KEY_ALARM));
        assertNull(event.getAttributes().get(Position.KEY_RESULT));

        Position quiet = (Position) decoder.decodeMessage(publish(
                "{\"a\":57,\"i\":\"E00034\",\"s\":0}"));
        assertNull(quiet.getAttributes().get(Position.KEY_ALARM));

    }

    @Test
    public void testAcknowledgements() throws Exception {

        var decoder = inject(new TestDecoder());
        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());

        Position unlock = (Position) decoder.decodeMessage(publish(
                "{\"a\":106,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", unlock.getAttributes().get(Position.KEY_RESULT));
        assertEquals(false, unlock.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_UNLOCK, unlock.getAttributes().get(Position.KEY_ALARM));

        Position lock = (Position) decoder.decodeMessage(publish(
                "{\"a\":108,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", lock.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, lock.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_LOCK, lock.getAttributes().get(Position.KEY_ALARM));

        Position failed = (Position) decoder.decodeMessage(publish(
                "{\"a\":106,\"i\":\"vehicle-123\",\"s\":1}"));
        assertEquals("1", failed.getAttributes().get(Position.KEY_RESULT));
        assertNull(failed.getAttributes().get(Position.KEY_LOCK));
        assertNull(failed.getAttributes().get(Position.KEY_ALARM));

        Position chainClosed = (Position) decoder.decodeMessage(publish(
                "{\"a\":84,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", chainClosed.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, chainClosed.getAttributes().get(Position.KEY_LOCK));

        Position chainOpen = (Position) decoder.decodeMessage(publish(
                "{\"a\":84,\"i\":\"vehicle-123\",\"s\":1}"));
        assertEquals(false, chainOpen.getAttributes().get(Position.KEY_LOCK));

        // Generic setting acks expose the bare status as the standard
        // result (0 = success, anything else = failure).
        Position assistAck = (Position) decoder.decodeMessage(publish(
                "{\"a\":50,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", assistAck.getAttributes().get(Position.KEY_RESULT));
        assertEquals(50, assistAck.getAttributes().get("ackAction"));

        Position assistFailed = (Position) decoder.decodeMessage(publish(
                "{\"a\":50,\"i\":\"vehicle-123\",\"s\":1}"));
        assertEquals("1", failed.getAttributes().get(Position.KEY_RESULT));

        // Version reply (22) carries vehicle power state in "s", not a
        // status code: informational only, never a command result.
        Position versionAck = (Position) decoder.decodeMessage(publish(
                "{\"a\":22,\"i\":\"vehicle-123\",\"h\":\"V1\",\"f\":\"V2\","
                        + "\"c\":\"123456\",\"m\":\"867584030387299\",\"s\":0}"));
        assertNull(versionAck.getAttributes().get(Position.KEY_RESULT));
        assertNull(versionAck.getAttributes().get("ackAction"));
        assertEquals("V1", versionAck.getAttributes().get(Position.KEY_VERSION_HW));
        assertEquals("V2", versionAck.getAttributes().get(Position.KEY_VERSION_FW));

    }

    @Test
    public void testPendingPowerAcks() throws Exception {

        var decoder = inject(new TestDecoder());
        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());

        // Only the power-off ack arrives for engineStop; it still confirms the lock.
        decoder.setPendingCommand(1L, Command.TYPE_ENGINE_STOP);
        Position powerOff = (Position) decoder.decodeMessage(publish(
                "{\"a\":4,\"i\":\"vehicle-123\",\"t\":136,\"s\":0,\"n\":123456}"));
        assertEquals("0", powerOff.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, powerOff.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_LOCK, powerOff.getAttributes().get(Position.KEY_ALARM));
        assertEquals(false, powerOff.getAttributes().get(Position.KEY_IGNITION));

        // And the power-on ack confirms the unlock after engineResume.
        decoder.setPendingCommand(1L, Command.TYPE_ENGINE_RESUME);
        Position powerOn = (Position) decoder.decodeMessage(publish(
                "{\"a\":2,\"i\":\"vehicle-123\",\"t\":150,\"s\":0,\"n\":1}"));
        assertEquals("0", powerOn.getAttributes().get(Position.KEY_RESULT));
        assertEquals(false, powerOn.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_UNLOCK, powerOn.getAttributes().get(Position.KEY_ALARM));
        assertEquals(true, powerOn.getAttributes().get(Position.KEY_IGNITION));

    }

    @Test
    public void testPendingPowerAndMotorAcks() throws Exception {

        var decoder = inject(new TestDecoder());
        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());

        // A motor acknowledgement does not consume the pending command, so the following
        // power acknowledgement is still attributed to the same typed command.
        decoder.setPendingCommand(1L, Command.TYPE_ENGINE_RESUME);
        Position unlock = (Position) decoder.decodeMessage(publish(
                "{\"a\":106,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", unlock.getAttributes().get(Position.KEY_RESULT));
        assertEquals(false, unlock.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_UNLOCK, unlock.getAttributes().get(Position.KEY_ALARM));

        Position powerOn = (Position) decoder.decodeMessage(publish(
                "{\"a\":2,\"i\":\"vehicle-123\",\"t\":150,\"s\":0,\"n\":1}"));
        assertEquals("0", powerOn.getAttributes().get(Position.KEY_RESULT));
        assertEquals(false, powerOn.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_UNLOCK, powerOn.getAttributes().get(Position.KEY_ALARM));
        assertEquals(true, powerOn.getAttributes().get(Position.KEY_IGNITION));

        decoder.setPendingCommand(1L, Command.TYPE_ENGINE_STOP);
        Position lock = (Position) decoder.decodeMessage(publish(
                "{\"a\":108,\"i\":\"vehicle-123\",\"s\":0}"));
        assertEquals("0", lock.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, lock.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_LOCK, lock.getAttributes().get(Position.KEY_ALARM));

        Position powerOff = (Position) decoder.decodeMessage(publish(
                "{\"a\":4,\"i\":\"vehicle-123\",\"t\":160,\"s\":0,\"n\":2}"));
        assertEquals("0", powerOff.getAttributes().get(Position.KEY_RESULT));
        assertEquals(true, powerOff.getAttributes().get(Position.KEY_LOCK));
        assertEquals(Position.ALARM_LOCK, powerOff.getAttributes().get(Position.KEY_ALARM));
        assertEquals(false, powerOff.getAttributes().get(Position.KEY_IGNITION));

    }

    @Test
    public void testVehicleParameters() throws Exception {

        var decoder = inject(new TestDecoder());

        verifyNull(decoder, MqttMessageBuilders.connect().clientId("vehicle-123").build());

        Position position = (Position) decoder.decodeMessage(publish(
                "{\"a\":16,\"k \":2025,\"p\":18,\"e\":0,\"b\":91,\"y\":3600,\"q\":120,\"w\":60,\"z\":2,\"c\":0}"));
        assertEquals(25, position.getAttributes().get(Position.KEY_SPEED_LIMIT));
        assertEquals(91, position.getAttributes().get(Position.KEY_BATTERY_LEVEL));
        assertEquals(3_600_000L, position.getAttributes().get(Position.KEY_HOURS));
        assertEquals(120_000.0, position.getAttributes().get(Position.KEY_ODOMETER));
        assertEquals(2_000.0, position.getAttributes().get(Position.KEY_ODOMETER_TRIP));

    }

}
