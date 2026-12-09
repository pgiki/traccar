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
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import io.netty.util.ReferenceCountUtil;
import jakarta.json.Json;
import jakarta.json.JsonNumber;
import jakarta.json.JsonObject;
import jakarta.json.JsonValue;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.BaseProtocolEncoder;
import org.traccar.NetworkMessage;
import org.traccar.Protocol;
import org.traccar.helper.NetworkUtil;
import org.traccar.model.Command;
import org.traccar.protocol.fitrider.FitriderCommandSet;

import java.io.StringReader;
import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

public class FitriderProtocolEncoder extends BaseProtocolEncoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(FitriderProtocolEncoder.class);

    /**
     * The firmware only processes the last message of a burst, so consecutive frames of a
     * multi-step command have to be spaced out. Measured acknowledgement latency is 1-6 seconds.
     */
    static final long SEQUENCE_INTERVAL_MILLIS = 6000;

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
    protected Object encodeCommand(Command command) {
        if (Command.TYPE_CUSTOM.equals(command.getType())) {
            return publishCustom(command);
        }
        FitriderCommandSet.Frame frame = FitriderCommandSet.single(command);
        return frame != null ? publish(command, frame.payload(), frame.action()) : null;
    }

    /**
     * Start and stop are two-step operations on this hardware: the power state and the motor
     * immobilizer are controlled by separate commands, so both have to be sent in order.
     */
    List<MqttPublishMessage> encodeSequence(Command command) {
        List<FitriderCommandSet.Frame> frames = FitriderCommandSet.sequence(command.getType());
        if (frames == null) {
            return null;
        }
        return frames.stream()
                .map(frame -> publish(command, frame.payload(), frame.action()))
                .toList();
    }

    @Override
    public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (msg instanceof NetworkMessage networkMessage
                && networkMessage.getMessage() instanceof Command command) {
            List<MqttPublishMessage> messages = encodeSequence(command);
            if (messages != null) {
                registerPendingCommand(ctx, command);
                LOGGER.info("[{}] id: {}, command type: {} sent ({} messages, {} ms apart)",
                        NetworkUtil.session(ctx.channel()), getUniqueId(command.getDeviceId()),
                        command.getType(), messages.size(), SEQUENCE_INTERVAL_MILLIS);
                SocketAddress remoteAddress = networkMessage.getRemoteAddress();
                ctx.write(new NetworkMessage(messages.get(0), remoteAddress), promise);
                for (int i = 1; i < messages.size(); i++) {
                    scheduleMessage(ctx, messages.get(i), remoteAddress, SEQUENCE_INTERVAL_MILLIS * i);
                }
                return;
            }
        }
        super.write(ctx, msg, promise);
    }

    private void scheduleMessage(
            ChannelHandlerContext ctx, MqttPublishMessage message, SocketAddress remoteAddress, long delay) {
        ctx.channel().eventLoop().schedule(() -> {
            if (ctx.channel().isActive()) {
                ctx.writeAndFlush(new NetworkMessage(message, remoteAddress), ctx.voidPromise());
            } else {
                ReferenceCountUtil.release(message);
            }
        }, delay, TimeUnit.MILLISECONDS);
    }

    private void registerPendingCommand(ChannelHandlerContext ctx, Command command) {
        FitriderProtocolDecoder decoder = ctx.channel().pipeline().get(FitriderProtocolDecoder.class);
        if (decoder != null) {
            decoder.setPendingCommand(command.getDeviceId(), command.getType());
        }
    }

}
