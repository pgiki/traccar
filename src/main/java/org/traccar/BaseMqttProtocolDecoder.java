/*
 * Copyright 2023 Anton Tananaev (anton@traccar.org)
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
package org.traccar;

import io.netty.channel.Channel;
import io.netty.handler.codec.mqtt.MqttConnectMessage;
import io.netty.handler.codec.mqtt.MqttConnectReturnCode;
import io.netty.handler.codec.mqtt.MqttMessage;
import io.netty.handler.codec.mqtt.MqttMessageBuilders;
import io.netty.handler.codec.mqtt.MqttMessageType;
import io.netty.handler.codec.mqtt.MqttPublishMessage;
import io.netty.handler.codec.mqtt.MqttQoS;
import io.netty.handler.codec.mqtt.MqttSubscribeMessage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.session.DeviceSession;

import java.net.SocketAddress;

public abstract class BaseMqttProtocolDecoder extends BaseProtocolDecoder {

    private static final Logger LOGGER = LoggerFactory.getLogger(BaseMqttProtocolDecoder.class);

    public BaseMqttProtocolDecoder(Protocol protocol) {
        super(protocol);
    }

    protected abstract Object decode(DeviceSession deviceSession, MqttPublishMessage message) throws Exception;

    protected boolean authenticate(MqttConnectMessage message) {
        return true;
    }

    @Override
    protected final Object decode(
            Channel channel, SocketAddress remoteAddress, Object msg) throws Exception {

        if (msg instanceof MqttMessage mqttMessage && mqttMessage.decoderResult().isFailure()) {
            // Netty produces a message with a null fixed header when a frame cannot be decoded
            if ("fitrider".equals(getProtocolName())) {
                LOGGER.warn("Malformed MQTT message from {}: {}",
                        remoteAddress, mqttMessage.decoderResult().cause().toString());
            } else {
                LOGGER.debug("Malformed MQTT message from {}", remoteAddress, mqttMessage.decoderResult().cause());
            }
            return null;
        }

        if ("fitrider".equals(getProtocolName()) && msg instanceof MqttMessage mqttMessage
                && mqttMessage.fixedHeader() != null
                && mqttMessage.fixedHeader().messageType() != MqttMessageType.PUBLISH) {
            LOGGER.info("MQTT message {} from {}",
                    mqttMessage.fixedHeader().messageType(), remoteAddress);
        }

        if (msg instanceof MqttConnectMessage message) {

            boolean authenticated = authenticate(message);
            DeviceSession deviceSession = authenticated ? getDeviceSession(
                    channel, remoteAddress, message.payload().clientIdentifier()) : null;

            MqttConnectReturnCode returnCode = deviceSession != null
                    ? MqttConnectReturnCode.CONNECTION_ACCEPTED
                    : authenticated
                            ? MqttConnectReturnCode.CONNECTION_REFUSED_IDENTIFIER_REJECTED
                            : MqttConnectReturnCode.CONNECTION_REFUSED_BAD_USER_NAME_OR_PASSWORD;

            MqttMessage response = MqttMessageBuilders.connAck().returnCode(returnCode).build();

            if (channel != null) {
                channel.writeAndFlush(new NetworkMessage(response, remoteAddress));
            }

        } else if (msg instanceof MqttSubscribeMessage message) {

            var responseBuilder = MqttMessageBuilders.subAck()
                    .packetId(message.variableHeader().messageId());
            for (var subscription : message.payload().topicSubscriptions()) {
                MqttQoS qos = subscription.qualityOfService().value() > 0
                        ? MqttQoS.AT_LEAST_ONCE : MqttQoS.AT_MOST_ONCE;
                responseBuilder.addGrantedQos(qos);
            }

            if (channel != null) {
                channel.writeAndFlush(new NetworkMessage(responseBuilder.build(), remoteAddress));
            }

        } else if (msg instanceof MqttMessage message
                && message.fixedHeader().messageType() == MqttMessageType.PINGREQ) {

            if (channel != null) {
                channel.writeAndFlush(new NetworkMessage(MqttMessage.PINGRESP, remoteAddress));
            }

        } else if (msg instanceof MqttPublishMessage message) {

            DeviceSession deviceSession = getDeviceSession(channel, remoteAddress);
            if (deviceSession == null) {
                return null;
            }

            Object result = decode(deviceSession, message);

            if (channel != null && message.fixedHeader().qosLevel().value() > 0) {
                MqttMessage response = MqttMessageBuilders.pubAck()
                        .packetId(message.variableHeader().packetId())
                        .build();
                channel.writeAndFlush(new NetworkMessage(response, remoteAddress));
            }

            return result;

        }

        return null;
    }

}
