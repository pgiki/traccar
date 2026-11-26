/*
 * Copyright 2026 Anton Tananaev (anton@traccar.org)
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.traccar.protocol;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import jakarta.json.Json;
import jakarta.json.JsonObject;
import jakarta.json.JsonNumber;
import jakarta.json.JsonValue;
import org.traccar.BaseProtocolEncoder;
import org.traccar.Protocol;
import org.traccar.model.Command;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

public class FitriderProtocolEncoder extends BaseProtocolEncoder {

    private final AtomicInteger nextMessageId = new AtomicInteger();

    public FitriderProtocolEncoder(Protocol protocol) {
        super(protocol);
    }

    private static JsonObject createPayload(int action) {
        return Json.createObjectBuilder().add("a", action).build();
    }

    private static JsonObject createPayload(int action, String key, int value) {
        return Json.createObjectBuilder().add("a", action).add(key, value).build();
    }

    private static MqttQoS getQos(int action) {
        return action == 3 || action == 13 || action == 49
                ? MqttQoS.AT_LEAST_ONCE : MqttQoS.AT_MOST_ONCE;
    }

    private MqttPublishMessage publish(Command command, JsonObject payload, int action) {
        return publish(command, payload.toString(), action);
    }

    private MqttPublishMessage publish(Command command, String payload, int action) {
        ByteBuf buffer = Unpooled.copiedBuffer(payload, StandardCharsets.UTF_8);
        MqttQoS qos = getQos(action);
        int messageId = qos == MqttQoS.AT_LEAST_ONCE
                ? nextMessageId.updateAndGet(current -> current == 65535 ? 1 : current + 1) : 0;
        try {
            return MqttMessageBuilders.publish()
                    .topicName(getUniqueId(command.getDeviceId()))
                    .qos(qos)
                    .payload(buffer)
                    .messageId(messageId)
                    .build();
        } finally {
            buffer.release();
        }
    }

    private MqttPublishMessage publishCustom(Command command) {
        String data = command.getString(Command.KEY_DATA);
        if (data == null) {
            return null;
        }
        try (var reader = Json.createReader(new StringReader(data))) {
            JsonObject payload = reader.readObject();
            JsonValue action = payload.get("a");
            if (!(action instanceof JsonNumber)) {
                return null;
            }
            return publish(command, data, payload.getInt("a"));
        } catch (RuntimeException e) {
            return null;
        }
    }

    @Override
    protected Object encodeCommand(Command command) {
        return switch (command.getType()) {
            case Command.TYPE_CUSTOM -> publishCustom(command);
            case Command.TYPE_ENGINE_STOP -> publish(command, createPayload(107), 107);
            case Command.TYPE_ENGINE_RESUME -> publish(command, createPayload(105), 105);
            case Command.TYPE_POSITION_SINGLE -> publish(command, createPayload(18), 18);
            case Command.TYPE_POWER_OFF -> publish(command, createPayload(3), 3);
            case Command.TYPE_REBOOT_DEVICE -> publish(command, createPayload(20), 20);
            case Command.TYPE_GET_DEVICE_STATUS -> publish(command, createPayload(15), 15);
            case Command.TYPE_GET_VERSION -> publish(command, createPayload(21), 21);
            case Command.TYPE_GET_MODEM_STATUS -> publish(command, createPayload(97), 97);
            case Command.TYPE_SET_INDICATOR -> publish(
                    command, createPayload(37, "d", command.getBoolean(Command.KEY_ENABLE) ? 1 : 0), 37);
            case Command.TYPE_SET_SPEED_LIMIT -> {
                int speed = command.getInteger(Command.KEY_DATA);
                yield speed >= 0 && speed <= 30
                        ? publish(command, createPayload(13, "k", 2000 + speed), 13) : null;
            }
            default -> null;
        };
    }

}
