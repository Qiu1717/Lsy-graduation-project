package cn.workshop;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.Comparator;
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
    record Rank(String code, String model, double value) {}
    record Day(LocalDate date, long borrowed, long returned) {}
    record Result(Summary total, List<ModelSummary> models, LocalDateTime measuredAt,
                  List<Rank> longestIdle, List<Rank> utilization, List<Rank> repairs,
                  LocalDate firstRecord, List<Day> movements) {}

    private static void rank(List<Rank> rows, String code, String model, double value) {
        if (value <= 0) return;
        rows.add(new Rank(code,model,value));
        rows.sort(Comparator.comparingDouble(Rank::value).reversed().thenComparing(Rank::code));
        if (rows.size() > 5) rows.remove(5);
    }

    private static class FixtureUsage {
        final String code, model;
        Duration lifetime = Duration.ZERO, borrowed = Duration.ZERO;
        long services;

        FixtureUsage(String code, String model) {
            this.code = code;
            this.model = model;
        }

        void finish(List<Rank> utilization, List<Rank> repairs) {
            if (lifetime.toMillis() > 0)
                rank(utilization,code,model,100.0 * borrowed.toMillis() / lifetime.toMillis());
            rank(repairs,code,model,services);
        }
    }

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
        List<Rank> longestIdle = new ArrayList<>(), utilization = new ArrayList<>(), repairs = new ArrayList<>();
        var days = new LinkedHashMap<LocalDate,Day>();
        for (int i = 29; i >= 0; i--) {
            var day = now.toLocalDate().minusDays(i);
            days.put(day,new Day(day,0,0));
        }
        LocalDate firstRecord = null;
        FixtureUsage fixture = null;
        LocalDateTime end = now;
        try (var events = db.usageEvents(model,station,state,cutoff)) {
            for (var event : events) {
                var group = models.computeIfAbsent(event.model(),key -> new Accumulator(event.modelName()));
                boolean current = fixture == null || !event.code().equals(fixture.code);
                if (current) {
                    if (fixture != null) fixture.finish(utilization,repairs);
                    fixture = new FixtureUsage(event.code(),event.model());
                    group.fixture(event.currentState());
                    total.fixture(event.currentState());
                    end = now;
                }
                if (event.happened() == null) continue;
                Duration elapsed = interval(event.happened(),end);
                boolean currentIdle = current && "IDLE".equals(event.currentState()) && "IDLE".equals(event.eventState());
                group.interval(event.eventState(),elapsed,currentIdle);
                total.interval(event.eventState(),elapsed,currentIdle);
                var day = event.happened().toLocalDate();
                if (firstRecord == null || day.isBefore(firstRecord)) firstRecord = day;
                if (currentIdle) rank(longestIdle,fixture.code,fixture.model,elapsed.getSeconds());
                fixture.lifetime = fixture.lifetime.plus(elapsed);
                if ("MAINTENANCE".equals(event.eventState())) fixture.services++;
                if ("BORROWED".equals(event.eventState())) {
                    fixture.borrowed = fixture.borrowed.plus(elapsed);
                    days.computeIfPresent(day,(d,v) -> new Day(d,v.borrowed()+1,v.returned()));
                    // 事件按实物倒序读取，已结束的借出区间以完好或损坏归还结束。
                    if (!current) days.computeIfPresent(end.toLocalDate(),(d,v) -> new Day(d,v.borrowed(),v.returned()+1));
                }
                end = event.happened();
            }
            if (fixture != null) fixture.finish(utilization,repairs);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        var rows = models.entrySet().stream().map(entry ->
            new ModelSummary(entry.getKey(),entry.getValue().name,entry.getValue().summary())).toList();
        return new Result(total.summary(),rows,now,longestIdle,utilization,repairs,firstRecord,List.copyOf(days.values()));
    }

    static Duration interval(LocalDateTime start, LocalDateTime end) {
        Duration elapsed = Duration.between(start,end);
        return elapsed.isNegative() ? Duration.ZERO : elapsed;
    }
}
