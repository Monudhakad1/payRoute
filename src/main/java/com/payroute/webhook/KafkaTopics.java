package com.payroute.webhook;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration
class KafkaTopics {

    static final String LIFECYCLE = "payroute.payment.lifecycle";

    @Bean
    NewTopic lifecycleTopic() {
        return TopicBuilder.name(LIFECYCLE).partitions(6).replicas(1).build();
    }
}
