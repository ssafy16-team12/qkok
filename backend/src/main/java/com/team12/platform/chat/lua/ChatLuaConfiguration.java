package com.team12.platform.chat.lua;

import java.util.List;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.redis.core.script.DefaultRedisScript;
import org.springframework.data.redis.core.script.RedisScript;

@Configuration
@Profile("chat")
@EnableConfigurationProperties(ChatRateLimitSettings.class)
class ChatLuaConfiguration {

	@Bean
	@SuppressWarnings("rawtypes")
	RedisScript<List> acceptChatScript() {
		DefaultRedisScript<List> script = new DefaultRedisScript<>();
		script.setLocation(new ClassPathResource("lua/accept_chat.lua"));
		script.setResultType(List.class);
		return script;
	}
}
