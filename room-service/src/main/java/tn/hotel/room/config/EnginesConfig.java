package tn.hotel.room.config;

import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import tn.hotel.room.pricing.PricingEngine;
import tn.hotel.room.pricing.PricingProperties;
import tn.hotel.room.recommendation.RecommendationEngine;
import tn.hotel.room.recommendation.RecommendationProperties;

import java.time.Clock;

@Configuration
@EnableConfigurationProperties({PricingProperties.class, RecommendationProperties.class})
public class EnginesConfig {

    @Bean
    public Clock clock() {
        return Clock.systemDefaultZone();
    }

    @Bean
    public PricingEngine pricingEngine(PricingProperties properties) {
        return new PricingEngine(properties);
    }

    @Bean
    public RecommendationEngine recommendationEngine(RecommendationProperties properties) {
        return new RecommendationEngine(properties);
    }
}
