package cn.workshop;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.workshop.Records.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;

@Service
@Transactional
class Workshop {
    final Store db;
    Workshop(Store db) { this.db = db; }

    static void check(boolean ok, String message) {
        if (!ok) throw new ResponseStatusException(BAD_REQUEST, message);
    }
    static void conflict(boolean ok, String message) {
        if (!ok) throw new ResponseStatusException(CONFLICT, message);
    }
    static <T> T found(T value) {
        if (value == null) throw new ResponseStatusException(NOT_FOUND, "记录不存在");
        return value;
    }
    static String id(String value) {
        check(value != null && value.matches("[A-Za-z0-9_-]{1,40}"), "编号限 1 至 40 位字母、数字、横线或下划线");
        return value;
    }
    static String label(String value) {
        check(value != null && !value.isBlank() && value.strip().length() <= 80, "名称或位置须填写，最多 80 个字符");
        return value.strip();
    }
    static void requireRole(Account user, String role) {
        if (!user.role().equals(role)) throw new ResponseStatusException(FORBIDDEN, "当前账号没有此操作权限");
    }
    static void validStations(List<String> selected, List<String> allowed) {
        check(selected != null && !selected.isEmpty() && new HashSet<>(selected).size() == selected.size()
            && allowed.containsAll(selected), "请选择有效且不重复的适配工位");
    }

    void model(String code, String name, List<String> stations) {
        validStations(stations, db.stations().stream().map(Named::code).toList());
        db.addModel(id(code), label(name));
        stations.forEach(s -> db.addModelFit(code, s));
    }
    void fixture(String code, String model, String location, List<String> stations, String actor) {
        validStations(stations, db.modelFits().stream().filter(f -> f.owner().equals(model)).map(Fit::station).toList());
        db.addFixture(id(code), model, label(location));
        stations.forEach(s -> db.addFit(code, s));
        db.event(code, null, "IDLE", actor, "登记入库", null, "");
    }

    record Need(String model, int quantity) {}
    record NewJob(String code, String station, String operator, List<Need> lines) {}
    void createJob(NewJob input) {
        var operator = found(db.account(id(input.operator())));
        check(operator.role().equals("OPERATOR"), "须选择操作员");
        check(db.stations().stream().anyMatch(s -> s.code().equals(input.station())), "工位不存在");
        check(input.lines() != null && !input.lines().isEmpty(), "请添加需求明细");
        var knownModels = db.models().stream().map(Named::code).toList();
        var seen = new HashSet<String>();
        for (var line : input.lines()) {
            check(line != null && knownModels.contains(line.model()) && seen.add(line.model())
                && line.quantity() >= 1 && line.quantity() <= 999, "型号须存在且不重复，数量范围 1 至 999");
        }
        db.addJob(id(input.code()), input.station(), operator.code());
        input.lines().forEach(l -> db.addLine(input.code(), l.model(), l.quantity()));
    }
    List<Match> match(String code) {
        var job = found(db.job(code));
        return db.jobLines(code).stream().map(l -> {
            var available = db.candidates(job.station(), l.model());
            return new Match(l.model(), l.quantity(), Math.max(0, l.quantity() - available.size()), available);
        }).toList();
    }
    void assign(String code, List<String> selected, String actor) {
        var job = found(db.lockJob(code));
        conflict(job.status().equals("PENDING"), "工单状态已变化，请刷新");
        check(selected != null && selected.stream().noneMatch(Objects::isNull) && new HashSet<>(selected).size() == selected.size(), "请选择不重复的实物");
        var required = new HashMap<String,Integer>();
        db.jobLines(code).forEach(l -> required.put(l.model(), l.quantity()));
        var actual = new HashMap<String,Integer>();
        var locked = new ArrayList<Fixture>();
        for (String fixture : selected.stream().sorted().toList()) {
            var f = found(db.lockFixture(fixture));
            conflict(f.state().equals("IDLE") && db.fitsAt(f.code(), job.station()) == 1, "夹具已被占用或不适配，请刷新候选清单");
            actual.merge(f.model(), 1, Integer::sum);
            locked.add(f);
        }
        conflict(actual.equals(required), "未满足整单需求，未分配任何夹具");
        locked.forEach(f -> change(f, "ALLOCATED", code, actor, "确认分配", "", f.location()));
        db.jobState(code, "ACTIVE");
    }
    void cancel(String code, String actor) {
        var job = found(db.lockJob(code));
        conflict(job.status().equals("ACTIVE"), "当前工单无法撤销分配");
        var fixtures = db.assigned(code);
        var count = db.jobLines(code).stream().mapToInt(Line::quantity).sum();
        conflict(fixtures.size() == count && fixtures.stream().allMatch(f -> f.state().equals("ALLOCATED")), "仅可在整单领用前撤销");
        fixtures.forEach(f -> change(f, "IDLE", code, actor, "撤销分配", "", f.location()));
        db.jobState(code, "PENDING");
    }
    void change(Fixture f, String target, String job, String actor, String action, String note, String location) {
        var occupied = target.equals("ALLOCATED") || target.equals("BORROWED");
        db.change(f.code(), target, occupied ? job : null, location);
        db.event(f.code(), f.state(), target, actor, action, job, note);
    }
    record Action(String action, String orderCode, String note) {}
    void action(String code, Action input, Account user) {
        String action = input.action() == null ? "" : input.action();
        String note = input.note() == null ? "" : input.note().strip();
        check(note.length() <= 160, "备注最多 160 字");
        if (action.equals("service") || action.equals("repair")) {
            requireRole(user, "MANAGER");
            var f = found(db.lockFixture(code));
            boolean service = action.equals("service");
            conflict(f.state().equals(service ? "IDLE" : "MAINTENANCE"), "当前状态无法执行该操作");
            String linked = service ? null : db.history(code).get(0).orderCode();
            change(f, service ? "MAINTENANCE" : "IDLE", linked, user.code(),
                service ? "登记送修" : "维修完成", note, service ? "维修区" : "工装库");
            return;
        }
        requireRole(user, "OPERATOR");
        check(Set.of("borrow", "return", "damaged").contains(action), "无效的业务动作");
        var job = found(db.lockJob(id(input.orderCode())));
        if (!job.operator().equals(user.code())) throw new ResponseStatusException(FORBIDDEN, "只能办理本人负责的工单");
        var f = found(db.lockFixture(code));
        boolean borrow = action.equals("borrow"), damaged = action.equals("damaged");
        conflict(code != null && job.code().equals(f.orderCode()) && f.state().equals(borrow ? "ALLOCATED" : "BORROWED"), "夹具状态或关联工单已变化");
        change(f, borrow ? "BORROWED" : damaged ? "MAINTENANCE" : "IDLE", job.code(), user.code(),
            borrow ? "登记领用" : damaged ? "损坏归还送修" : "完好归还", note, borrow ? "工位 " + job.station() : damaged ? "维修区" : "工装库");
        if (!borrow && db.assigned(job.code()).isEmpty()) db.jobState(job.code(), "DONE");
    }
    record History(List<Event> events, List<Idle> idle) {}
    History history(String code) {
        found(db.fixture(code));
        var events = db.history(code);
        var idle = new ArrayList<Idle>();
        var now = LocalDateTime.now();
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            if (!e.toState().equals("IDLE")) continue;
            var end = i == 0 ? null : events.get(i - 1).happened();
            idle.add(new Idle(e.happened(), end, Math.max(0, Duration.between(e.happened(), end == null ? now : end).getSeconds())));
        }
        return new History(events, idle);
    }
}
