package com.team12.platform.chat.ws;

import java.util.Set;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Lazy;
import org.springframework.context.annotation.Profile;
import org.springframework.messaging.simp.config.ChannelRegistration;
import org.springframework.messaging.simp.config.MessageBrokerRegistry;
import org.springframework.scheduling.TaskScheduler;
import org.springframework.web.socket.config.annotation.EnableWebSocketMessageBroker;
import org.springframework.web.socket.config.annotation.StompEndpointRegistry;
import org.springframework.web.socket.config.annotation.WebSocketMessageBrokerConfigurer;
import org.springframework.web.socket.config.annotation.WebSocketTransportRegistration;

import com.team12.platform.common.security.JwtCookieAuthenticator;
import com.team12.platform.room.service.RoomQueryService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

@Configuration(proxyBeanMethods = false)
@Profile("chat")
@EnableWebSocketMessageBroker
@EnableConfigurationProperties(ChatWebSocketSettings.class)
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
class ChatWebSocketConfiguration implements WebSocketMessageBrokerConfigurer {
	private static final long HEARTBEAT_MILLIS = 10_000;

	private final JwtCookieAuthenticator authenticator;
	private final ChatWebSocketSettings settings;
	private final ChatSessionRegistry sessions;
	private final RoomQueryService rooms;
	private final ChatBroadcaster broadcaster;
	private TaskScheduler heartbeatScheduler;

	@Autowired
	void setHeartbeatScheduler(
		@Lazy
		@Qualifier("messageBrokerTaskScheduler")
		TaskScheduler scheduler) {
		this.heartbeatScheduler = scheduler;
	}

	@Override
	public void registerStompEndpoints(StompEndpointRegistry registry) {
		registry.addEndpoint("/ws")
			.setAllowedOrigins(settings.allowedOrigins().toArray(String[]::new))
			.addInterceptors(
				new OriginHandshakeGuard(Set.copyOf(settings.allowedOrigins())),
				new JwtHandshakeGuard(authenticator))
			.setHandshakeHandler(new JwtPrincipalHandshakeHandler());
	}

	@Override
	public void configureClientInboundChannel(ChannelRegistration registration) {
		registration.interceptors(new StompCsrfGuard(), new ClientDestinationGuard(),
			new RoomAccessGuard(rooms, broadcaster));
	}

	@Override
	public void configureWebSocketTransport(WebSocketTransportRegistration registration) {
		registration.addDecoratorFactory(handler -> new SessionTrackingHandler(handler, sessions));
	}

	@Override
	public void configureMessageBroker(MessageBrokerRegistry registry) {
		registry.enableSimpleBroker("/topic", "/queue")
			.setHeartbeatValue(new long[] {HEARTBEAT_MILLIS, HEARTBEAT_MILLIS})
			.setTaskScheduler(heartbeatScheduler);
		registry.setApplicationDestinationPrefixes("/app");
	}
}
