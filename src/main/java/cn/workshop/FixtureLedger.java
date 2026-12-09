package cn.workshop;

import java.time.LocalDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Service;

import static cn.workshop.Records.*;
import static cn.workshop.Workshop.check;
import static cn.workshop.Workshop.operatorScope;

@Service
class FixtureLedger {
    private static final List<String> STATES = List.of("IDLE", "ALLOCATED", "BORROWED", "MAINTENANCE");
    private final Store db;

    FixtureLedger(Store db) {
        this.db = db;
    }

    record Result(List<LedgerFixture> rows, List<Fit> fits, Map<String,Long> counts,
                  long total, int page, int size, LocalDateTime measuredAt) {}

    Result search(Account user, String keyword, String location, String model, String station, String state, int idleDays,
                  int page, int size) {
        validateStateAndIdleDays(state,idleDays);
        check(keyword == null || keyword.length() <= 80, "搜索内容最多 80 个字符");
        check(location == null || location.length() <= 80, "存放位置最多 80 个字符");
        check(page >= 1 && size >= 1 && size <= 50, "页码须为正整数，每页最多 50 条");
        var term = keyword == null || keyword.isBlank() ? null : keyword.strip();
        var place = location == null || location.isBlank() ? null : location.strip();
        var now = LocalDateTime.now();
        var cutoff = idleCutoff(now,idleDays);
        Map<String, Long> counts = new LinkedHashMap<>();
        STATES.forEach(key -> counts.put(key, 0L));
        db.ledgerCounts(term, place, model, station, cutoff).forEach(row -> counts.put(row.state(), row.count()));
        long total = state == null ? counts.values().stream().mapToLong(Long::longValue).sum() : counts.get(state);
        long pages = Math.max(1, (total + size - 1) / size);
        int current = (int)Math.min(page, pages);
        long offset = (current - 1L) * size;
        var rows = total == 0 ? List.<LedgerFixture>of()
            : db.ledgerRows(term, place, model, station, cutoff, state, operatorScope(user), size, offset);
        var fits = rows.isEmpty() ? List.<Fit>of() : db.pageFits(rows.stream().map(LedgerFixture::code).toList());
        return new Result(rows, fits, counts, total, current, size, now);
    }

    static void validateStateAndIdleDays(String state, int idleDays) {
        check(state == null || STATES.contains(state), "请选择有效的夹具状态");
        check(idleDays >= 0 && idleDays <= 3650, "最少闲置天数须在 0 至 3650 之间");
    }

    static LocalDateTime idleCutoff(LocalDateTime now, int idleDays) {
        return idleDays == 0 ? null : now.minusDays(idleDays);
    }
}
