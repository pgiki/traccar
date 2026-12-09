package org.traccar.protocol;

import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import org.junit.jupiter.api.Test;
import org.traccar.NetworkMessage;
import org.traccar.ProtocolTest;
import org.traccar.model.Command;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

public class FitriderProtocolEncoderTest extends ProtocolTest {

    private static Command command(String type, String data) {
        Command command = new Command();
        command.setDeviceId(1);
        command.setType(type);
        command.set(Command.KEY_DATA, data);
        return command;
    }

    @Test
    public void testEncodeCommands() throws Exception {

        var encoder = inject(new FitriderProtocolEncoder(null));

        MqttPublishMessage message =
                (MqttPublishMessage) encoder.encodeCommand(command(Command.TYPE_ENGINE_STOP, null));
        assertEquals("123456789012345", message.variableHeader().topicName());
        assertEquals(MqttQoS.AT_MOST_ONCE, message.fixedHeader().qosLevel());
        assertEquals("{\"a\":107}", message.payload().toString(StandardCharsets.UTF_8));

        message = (MqttPublishMessage) encoder.encodeCommand(command(Command.TYPE_SET_SPEED_LIMIT, "20"));
        assertEquals(MqttQoS.AT_LEAST_ONCE, message.fixedHeader().qosLevel());
        assertEquals("{\"a\":13,\"k\":2020}", message.payload().toString(StandardCharsets.UTF_8));

        message = (MqttPublishMessage) encoder.encodeCommand(command(
                Command.TYPE_CUSTOM, "{\"a\":71}"));
        assertEquals("{\"a\":71}", message.payload().toString(StandardCharsets.UTF_8));

        message = (MqttPublishMessage) encoder.encodeCommand(command(
                Command.TYPE_CUSTOM, "{\"a\":101,\"u\":\"iot.example.com:5269:user:password:\"}"));
        assertEquals(MqttQoS.AT_MOST_ONCE, message.fixedHeader().qosLevel());
        assertEquals("{\"a\":101,\"u\":\"iot.example.com:5269:user:password:\"}",
                message.payload().toString(StandardCharsets.UTF_8));

        var sequence = encoder.encodeSequence(command(Command.TYPE_ENGINE_RESUME, null));
        assertEquals(2, sequence.size());
        assertEquals("{\"a\":105}", sequence.get(0).payload().toString(StandardCharsets.UTF_8));
        assertEquals("{\"a\":1}", sequence.get(1).payload().toString(StandardCharsets.UTF_8));

        sequence = encoder.encodeSequence(command(Command.TYPE_ENGINE_STOP, null));
        assertEquals(2, sequence.size());
        assertEquals("{\"a\":107}", sequence.get(0).payload().toString(StandardCharsets.UTF_8));
        assertEquals("{\"a\":3}", sequence.get(1).payload().toString(StandardCharsets.UTF_8));
        assertEquals(MqttQoS.AT_LEAST_ONCE, sequence.get(1).fixedHeader().qosLevel());

        assertNull(encoder.encodeSequence(command(Command.TYPE_CUSTOM, "{\"a\":71}")));

        assertNull(encoder.encodeCommand(command(Command.TYPE_SET_SPEED_LIMIT, "31")));
        assertNull(encoder.encodeCommand(command(Command.TYPE_CUSTOM, "not json")));

    }

    @Test
    public void testWritePowerSequences() throws Exception {

        var encoder = inject(new FitriderProtocolEncoder(null));
        var channel = new EmbeddedChannel(encoder);
        var address = new InetSocketAddress("127.0.0.1", 5269);

        channel.writeOutbound(new NetworkMessage(command(Command.TYPE_ENGINE_RESUME, null), address));
        MqttPublishMessage unlock = (MqttPublishMessage) ((NetworkMessage) channel.readOutbound()).getMessage();
        assertEquals("{\"a\":105}", unlock.payload().toString(StandardCharsets.UTF_8));
        assertNull(channel.readOutbound());

        channel.advanceTimeBy(FitriderProtocolEncoder.SEQUENCE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
        channel.runScheduledPendingTasks();
        MqttPublishMessage powerOn = (MqttPublishMessage) ((NetworkMessage) channel.readOutbound()).getMessage();
        assertEquals("{\"a\":1}", powerOn.payload().toString(StandardCharsets.UTF_8));
        assertNull(channel.readOutbound());

        channel.writeOutbound(new NetworkMessage(command(Command.TYPE_ENGINE_STOP, null), address));
        MqttPublishMessage lock = (MqttPublishMessage) ((NetworkMessage) channel.readOutbound()).getMessage();
        assertEquals("{\"a\":107}", lock.payload().toString(StandardCharsets.UTF_8));
        assertNull(channel.readOutbound());

        channel.advanceTimeBy(FitriderProtocolEncoder.SEQUENCE_INTERVAL_MILLIS, TimeUnit.MILLISECONDS);
        channel.runScheduledPendingTasks();
        MqttPublishMessage powerOff = (MqttPublishMessage) ((NetworkMessage) channel.readOutbound()).getMessage();
        assertEquals("{\"a\":3}", powerOff.payload().toString(StandardCharsets.UTF_8));
        assertNull(channel.readOutbound());

        channel.finishAndReleaseAll();

    }

}
