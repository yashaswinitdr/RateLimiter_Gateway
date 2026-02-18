package com.ratelimit.demo.config;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.data.redis.connection.RedisConnectionFactory;
import org.springframework.data.redis.core.RedisTemplate;
import org.springframework.data.redis.serializer.StringRedisSerializer;

@Configuration  // Tells Spring: this class contains configuration
public class RedisConfig {
    
    @Bean  // Tells Spring: create and manage this object
    public RedisTemplate<String, String> redisTemplate(
            RedisConnectionFactory connectionFactory) {
        
        // RedisTemplate = Spring's way to interact with Redis
        RedisTemplate<String, String> template = new RedisTemplate<>();
        
        // Set connection (how to connect to Redis)
        template.setConnectionFactory(connectionFactory);
        
        // Set serializers (how to convert Java objects to Redis format)
        template.setKeySerializer(new StringRedisSerializer());
        template.setValueSerializer(new StringRedisSerializer());
        
        return template;
    }
}