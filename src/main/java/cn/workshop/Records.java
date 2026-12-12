package cn.workshop;

import java.time.LocalDateTime;
import java.util.List;

public final class Records {
    public record Account(String code, String name, String role, boolean enabled) {}
    public record AccountChange(long id, String actor, String actionName, String previousValue,
                                String nextValue, LocalDateTime happened) {}
    public record Named(String code, String name) {}
    public record Station(String code, String name, boolean enabled) {}
    public record Fit(String owner, String station) {}
    public record Fixture(String code, String model, String location, String state, String orderCode) {}
    public record Job(String code, String station, String operator, String status, LocalDateTime created) {}
    public record Line(String orderCode, String model, int quantity) {}
    public record OrderChange(long id, String actor, String actionName, LocalDateTime happened) {}
    public record Event(long id, String fixture, String fromState, String toState, String actor,
                        String actionName, String orderCode, String note, LocalDateTime happened) {}
    public record Idle(LocalDateTime start, LocalDateTime end, long seconds) {}
    public record LocationChange(long id, String previousLocation, String location, String actor, LocalDateTime happened) {}
    public record Match(String model, int quantity, int shortage, List<Fixture> candidates) {}
    public record MatchReview(String code, String model, String state, String orderCode, LocalDateTime idleSince) {}
    public record LedgerFixture(String code, String model, String modelName, String location, String state,
                                String orderCode, LocalDateTime idleSince) {}
    public record StateCount(String state, long count) {}
    public record UsageEvent(String code, String model, String modelName, String currentState,
                             String eventState, LocalDateTime happened) {}
}
