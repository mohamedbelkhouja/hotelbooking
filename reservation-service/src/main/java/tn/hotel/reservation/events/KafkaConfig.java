package tn.hotel.reservation.events;

import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

@Configuration
public class KafkaConfig {

    @Bean
    public NewTopic hotelEventsTopic() {
        return TopicBuilder.name(EventTypes.TOPIC).partitions(3).replicas(1).build();
    }

    /** Erreur de traitement : 5 nouvelles tentatives espacées de 2 s, puis l'événement est journalisé et ignoré. */
    @Bean
    public DefaultErrorHandler kafkaErrorHandler() {
        return new DefaultErrorHandler(new FixedBackOff(2000L, 5L));
    }
}
