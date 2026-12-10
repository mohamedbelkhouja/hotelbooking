package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class RecommendationsDto {
    private String profileSummary;
    private Integer candidatesEvaluated;
    private List<RoomRecommendationDto> recommendations;
}
