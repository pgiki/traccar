package org.traccar.protocol;

import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import org.junit.jupiter.api.Test;
import org.traccar.ProtocolTest;
import org.traccar.model.Command;

import java.nio.charset.StandardCharsets;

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

        assertNull(encoder.encodeCommand(command(Command.TYPE_SET_SPEED_LIMIT, "31")));
        assertNull(encoder.encodeCommand(command(Command.TYPE_CUSTOM, "not json")));

    }

}
