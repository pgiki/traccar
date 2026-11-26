/*
 * Copyright 2012 - 2025 Anton Tananaev (anton@traccar.org)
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

import io.netty.bootstrap.AbstractBootstrap;
import io.netty.bootstrap.Bootstrap;
import io.netty.bootstrap.ServerBootstrap;
import io.netty.channel.Channel;
import io.netty.channel.group.ChannelGroup;
import io.netty.channel.group.DefaultChannelGroup;
import io.netty.channel.socket.nio.NioDatagramChannel;
import io.netty.channel.socket.nio.NioServerSocketChannel;
import io.netty.handler.ssl.SslHandler;
import io.netty.util.concurrent.GlobalEventExecutor;
import org.traccar.config.Config;
import org.traccar.config.Keys;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import java.io.InputStream;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;

public abstract class TrackerServer implements TrackerConnector {

    private final boolean datagram;
    private final boolean secure;
    private final SSLContext sslContext;

    @SuppressWarnings("rawtypes")
    private final AbstractBootstrap bootstrap;

    private final int port;
    private final String address;

    private final ChannelGroup channelGroup = new DefaultChannelGroup(GlobalEventExecutor.INSTANCE);

    @Override
    public boolean isDatagram() {
        return datagram;
    }

    @Override
    public boolean isSecure() {
        return secure;
    }

    public TrackerServer(Config config, String protocol, boolean datagram) {
        secure = config.getBoolean(Keys.PROTOCOL_SSL.withPrefix(protocol));
        sslContext = secure ? getSslContext(config, protocol) : null;
        address = config.getString(Keys.PROTOCOL_ADDRESS.withPrefix(protocol));
        port = config.getInteger(Keys.PROTOCOL_PORT.withPrefix(protocol));

        BasePipelineFactory pipelineFactory = new BasePipelineFactory(this, config, protocol) {
            @Override
            protected void addTransportHandlers(PipelineBuilder pipeline) {
                try {
                    if (isSecure()) {
                        SSLEngine engine = sslContext.createSSLEngine();
                        engine.setUseClientMode(false);
                        pipeline.addLast(new SslHandler(engine));
                    }
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            }

            @Override
            protected void addProtocolHandlers(PipelineBuilder pipeline) {
                TrackerServer.this.addProtocolHandlers(pipeline, config);
            }
        };

        this.datagram = datagram;
        var eventLoopGroupFactory = Main.getInjector().getInstance(EventLoopGroupFactory.class);
        if (datagram) {
            bootstrap = new Bootstrap()
                    .group(eventLoopGroupFactory.getWorkerGroup())
                    .channel(NioDatagramChannel.class)
                    .handler(pipelineFactory);
        } else {
            bootstrap = new ServerBootstrap()
                    .group(eventLoopGroupFactory.getBossGroup(), eventLoopGroupFactory.getWorkerGroup())
                    .channel(NioServerSocketChannel.class)
                    .childHandler(pipelineFactory);
        }
    }

    private static SSLContext getSslContext(Config config, String protocol) {
        String keyStorePath = config.getString(Keys.PROTOCOL_SSL_KEYSTORE.withPrefix(protocol));
        if (keyStorePath == null) {
            try {
                return SSLContext.getDefault();
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        String keyStoreType = config.getString(Keys.PROTOCOL_SSL_KEYSTORE_TYPE.withPrefix(protocol));
        if (keyStoreType == null) {
            keyStoreType = KeyStore.getDefaultType();
        }
        String keyStorePassword = config.getString(Keys.PROTOCOL_SSL_KEYSTORE_PASSWORD.withPrefix(protocol));
        char[] password = keyStorePassword != null ? keyStorePassword.toCharArray() : new char[0];

        try {
            KeyStore keyStore = KeyStore.getInstance(keyStoreType);
            try (InputStream inputStream = Files.newInputStream(Path.of(keyStorePath))) {
                keyStore.load(inputStream, password);
            }
            KeyManagerFactory keyManagerFactory =
                    KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            keyManagerFactory.init(keyStore, password);
            SSLContext sslContext = SSLContext.getInstance("TLS");
            sslContext.init(keyManagerFactory.getKeyManagers(), null, null);
            return sslContext;
        } catch (Exception e) {
            throw new RuntimeException("Failed to initialize SSL context for protocol " + protocol, e);
        }
    }

    protected abstract void addProtocolHandlers(PipelineBuilder pipeline, Config config);

    @Override
    public int getPort() {
        return port;
    }

    public String getAddress() {
        return address;
    }

    @Override
    public ChannelGroup getChannelGroup() {
        return channelGroup;
    }

    @Override
    public void start() throws Exception {
        if (address == null) {
            bind(new InetSocketAddress(port));
        } else {
            for (String value : address.split(",")) {
                bind(new InetSocketAddress(value.trim(), port));
            }
        }
    }

    private void bind(InetSocketAddress endpoint) {
        Channel channel = bootstrap.bind(endpoint).syncUninterruptibly().channel();
        if (channel != null) {
            getChannelGroup().add(channel);
        }
    }

    @Override
    public void stop() {
        channelGroup.close().awaitUninterruptibly();
    }

}
