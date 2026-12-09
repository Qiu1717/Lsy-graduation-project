package cn.workshop;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

@Service
class FixtureStatistics {
    private final Store db;

    FixtureStatistics(Store db) {
        this.db = db;
    }

    record Summary(long fixtures, long idleFixtures, long idleSeconds, long currentIdleSeconds,
                   long allocatedSeconds, long borrowedSeconds, long maintenanceSeconds) {}
    record ModelSummary(String model, String name, Summary summary) {}
    record Result(Summary total, List<ModelSummary> models, LocalDateTime measuredAt) {}

    private static class Accumulator {
        final String name;
        long fixtures;
        long idleFixtures;
        Duration currentIdle = Duration.ZERO;
        final Map<String,Duration> intervals = new LinkedHashMap<>();

        Accumulator(String name) {
            this.name = name;
        }

        void fixture(String state) {
            fixtures++;
            if ("IDLE".equals(state)) idleFixtures++;
        }

        void interval(String state, Duration elapsed, boolean currentIdleInterval) {
            intervals.merge(state,elapsed,Duration::plus);
            if (currentIdleInterval) currentIdle = currentIdle.plus(elapsed);
        }

        Summary summary() {
            return new Summary(fixtures,idleFixtures,seconds("IDLE"),currentIdle.getSeconds(),
                seconds("ALLOCATED"),seconds("BORROWED"),seconds("MAINTENANCE"));
        }

        private long seconds(String state) {
            return intervals.getOrDefault(state,Duration.ZERO).getSeconds();
        }
    }

    Result report(String model, String station, String state, int idleDays) {
        FixtureLedger.validateStateAndIdleDays(state,idleDays);
        var now = LocalDateTime.now();
        var cutoff = FixtureLedger.idleCutoff(now,idleDays);
        var total = new Accumulator("");
        Map<String,Accumulator> models = new LinkedHashMap<>();
        String lastCode = null;
        LocalDateTime end = now;
        try (var events = db.usageEvents(model,station,state,cutoff)) {
            for (var event : events) {
                var group = models.computeIfAbsent(event.model(),key -> new Accumulator(event.modelName()));
                boolean current = !event.code().equals(lastCode);
                if (current) {
                    group.fixture(event.currentState());
                    total.fixture(event.currentState());
                    lastCode = event.code();
                    end = now;
                }
                if (event.happened() == null) continue;
                Duration elapsed = interval(event.happened(),end);
                boolean currentIdle = current && "IDLE".equals(event.currentState()) && "IDLE".equals(event.eventState());
                group.interval(event.eventState(),elapsed,currentIdle);
                total.interval(event.eventState(),elapsed,currentIdle);
                end = event.happened();
            }
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        var rows = models.entrySet().stream().map(entry ->
            new ModelSummary(entry.getKey(),entry.getValue().name,entry.getValue().summary())).toList();
        return new Result(total.summary(),rows,now);
    }

    static Duration interval(LocalDateTime start, LocalDateTime end) {
        Duration elapsed = Duration.between(start,end);
        return elapsed.isNegative() ? Duration.ZERO : elapsed;
    }
}
