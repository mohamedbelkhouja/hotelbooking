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
public class RoomRecommendationDto {
    private Integer rank;
    private Integer score;
    /** ex. "95/100" */
    private String scoreLabel;
    private String summary;
    private RoomDto room;
    private List<ScoreDetailDto> details;
}
