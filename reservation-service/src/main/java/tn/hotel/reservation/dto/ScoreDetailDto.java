package tn.hotel.reservation.dto;

import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class ScoreDetailDto {
    private String criterion;
    private Double weight;
    private Double points;
    private Boolean applicable;
    private String explanation;
}
