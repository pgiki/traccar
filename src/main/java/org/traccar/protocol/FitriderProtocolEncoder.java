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
import io.netty.channel.Channel;
import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import jakarta.json.Json;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.traccar.BaseProtocolEncoder;
import org.traccar.Protocol;
import org.traccar.model.Command;
import org.traccar.protocol.fitrider.FitriderCommandSet;

import java.io.StringReader;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicInteger;

public class FitriderProtocolEncoder extends BaseProtocolEncoder {

    private final AtomicInteger nextMessageId = new AtomicInteger();

    public FitriderProtocolEncoder(Protocol protocol) {
        super(protocol);
    }

    private MqttPublishMessage publish(Command command, JsonObject payload, int action) {
        return publish(command, payload.toString(), action);
    }

    private MqttPublishMessage publish(Command command, String payload, int action) {
        ByteBuf buffer = Unpooled.copiedBuffer(payload, StandardCharsets.UTF_8);
        MqttQoS qos = FitriderCommandSet.qos(action);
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
    protected Object encodeCommand(Channel channel, Command command) {
        if (Command.TYPE_ENGINE_STOP.equals(command.getType())
                || Command.TYPE_ENGINE_RESUME.equals(command.getType())) {
            registerPendingCommand(channel, command);
        }
        return encodeCommand(command);
    }

    @Override
    protected Object encodeCommand(Command command) {
        if (Command.TYPE_CUSTOM.equals(command.getType())) {
            return publishCustom(command);
        }
        FitriderCommandSet.Frame frame = FitriderCommandSet.single(command);
        return frame != null ? publish(command, frame.payload(), frame.action()) : null;
    }

    private void registerPendingCommand(Channel channel, Command command) {
        if (channel == null) {
            return;
        }
        FitriderProtocolDecoder decoder = channel.pipeline().get(FitriderProtocolDecoder.class);
        if (decoder != null) {
            decoder.setPendingCommand(command.getDeviceId(), command.getType());
        }
    }

}
