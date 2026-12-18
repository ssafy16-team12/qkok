package com.team12.platform.chat.ws;

import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageDeliveryException;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.support.ChannelInterceptor;
import org.springframework.messaging.support.MessageHeaderAccessor;

class ClientDestinationGuard implements ChannelInterceptor {
	private static final String APPLICATION_PREFIX = "/app/";

	@Override
	public Message<?> preSend(Message<?> message, MessageChannel channel) {
		StompHeaderAccessor accessor = MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
		if (accessor != null && StompCommand.SEND.equals(accessor.getCommand())) {
			String destination = accessor.getDestination();
			if (destination == null || !destination.startsWith(APPLICATION_PREFIX)) {
				throw new MessageDeliveryException("클라이언트는 /app 목적지로만 보낼 수 있습니다.");
			}
		}
		return message;
	}
}
