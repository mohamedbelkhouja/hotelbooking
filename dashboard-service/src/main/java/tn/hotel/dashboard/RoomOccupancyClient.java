package tn.hotel.dashboard;

import io.grpc.ManagedChannel;
import io.grpc.ManagedChannelBuilder;
import jakarta.annotation.PreDestroy;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import tn.hotel.room.v1.OccupancyRequest;
import tn.hotel.room.v1.OccupancyResponse;
import tn.hotel.room.v1.RoomServiceGrpc;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;

/** Occupation réelle via gRPC GetOccupancy (room-service, source de vérité des blocages). */
@Component
public class RoomOccupancyClient {

    private final ManagedChannel channel;
    private final RoomServiceGrpc.RoomServiceBlockingStub stub;
    private final long deadlineMs;

    public RoomOccupancyClient(@Value("${room.grpc.host}") String host,
                               @Value("${room.grpc.port}") int port,
                               @Value("${room.grpc.deadline-ms}") long deadlineMs) {
        this.channel = ManagedChannelBuilder.forAddress(host, port).usePlaintext().build();
        this.stub = RoomServiceGrpc.newBlockingStub(channel);
        this.deadlineMs = deadlineMs;
    }

    public Map<String, Object> occupancy(int days) {
        OccupancyResponse r = stub.withDeadlineAfter(deadlineMs, TimeUnit.MILLISECONDS)
                .getOccupancy(OccupancyRequest.newBuilder().setDays(days).build());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("date", r.getDate());
        m.put("totalRooms", r.getTotalRooms());
        m.put("availableRooms", r.getAvailableRooms());
        m.put("occupiedRooms", r.getOccupiedRooms());
        m.put("upcomingReservedRooms", r.getUpcomingReservedRooms());
        m.put("occupancyRate", r.getOccupancyRate());
        m.put("computedAt", r.getComputedAt());
        m.put("daily", r.getDailyList().stream().map(d -> Map.of(
                "date", d.getDate(),
                "bookedRooms", d.getBookedRooms(),
                "availableRooms", d.getAvailableRooms(),
                "occupancyRate", d.getOccupancyRate())).toList());
        m.put("byType", r.getByTypeList().stream().map(t -> Map.of(
                "type", t.getType(),
                "totalRooms", t.getTotalRooms(),
                "occupiedRooms", t.getOccupiedRooms())).toList());
        return m;
    }

    @PreDestroy
    public void close() {
        channel.shutdown();
    }
}
