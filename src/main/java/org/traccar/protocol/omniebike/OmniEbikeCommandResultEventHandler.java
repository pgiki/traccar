/*
 * Copyright 2024 - 2026 Anton Tananaev (anton@traccar.org)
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
package org.traccar.protocol.omniebike;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.traccar.database.NotificationManager;
import org.traccar.model.Event;
import org.traccar.model.Position;

import java.util.Date;
import java.util.List;
import java.util.Map;

/**
 * Pipeline handler registered only in the OmniEbike pipeline, after the decoder
 * and before the shared processing handler. Settings echo-back positions carry
 * their semantic values next to the standard result attribute; this handler
 * copies them onto the commandResult event so they are not dropped.
 */
public class OmniEbikeCommandResultEventHandler extends ChannelInboundHandlerAdapter {

    private static final Logger LOGGER = LoggerFactory.getLogger(OmniEbikeCommandResultEventHandler.class);

    private static final List<String> COMMAND_RESULT_ECHO_ATTRIBUTES = List.of(
            "headlight",
            "speedMode",
            Position.KEY_THROTTLE,
            "taillight",
            "lowSpeedLimit",
            "midSpeedLimit",
            "highSpeedLimit",
            "speedMeterMph",
            "cruiseControl",
            "startMode",
            "speedModeBtn",
            "headlightBtn",
            "audioAlertCode",
            "externalDeviceOp",
            "externalDeviceResult");

    private final NotificationManager notificationManager;

    public OmniEbikeCommandResultEventHandler(NotificationManager notificationManager) {
        this.notificationManager = notificationManager;
    }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object msg) {
        if (msg instanceof Position position) {
            Object commandResult = position.getAttributes().get(Position.KEY_RESULT);
            if (commandResult != null) {
                try {
                    Event event = new Event(Event.TYPE_COMMAND_RESULT, position);
                    if (event.getEventTime() == null) {
                        event.setEventTime(position.getServerTime() != null ? position.getServerTime() : new Date());
                    }
                    event.set(Position.KEY_RESULT, (String) commandResult);
                    Object lock = position.getAttributes().get(Position.KEY_LOCK);
                    if (lock instanceof Boolean lockState) {
                        event.set(Position.KEY_LOCK, lockState);
                    }
                    for (String key : COMMAND_RESULT_ECHO_ATTRIBUTES) {
                        Object value = position.getAttributes().get(key);
                        if (value != null) {
                            event.add(Map.entry(key, value));
                        }
                    }
                    notificationManager.updateEvents(Map.of(event, position));
                    // The shared handler also emits on KEY_RESULT; removing it
                    // prevents a duplicate bare commandResult event downstream.
                    position.removeAttribute(Position.KEY_RESULT);
                } catch (RuntimeException e) {
                    LOGGER.warn("OmniEbike command result event failed", e);
                }
            }
        }
        ctx.fireChannelRead(msg);
    }

}
