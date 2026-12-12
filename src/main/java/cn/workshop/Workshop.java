package cn.workshop;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;
import static org.springframework.http.HttpStatus.*;
import static cn.workshop.Records.*;

import java.time.Duration;
import java.time.LocalDateTime;
import java.util.*;
import java.util.function.Function;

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
    // MySQL 的排序规则可能忽略大小写，业务编号必须与登记值完全一致。
    static <T> T foundByCode(String code, T value, Function<T,String> key) {
        return found(value != null && code.equals(key.apply(value)) ? value : null);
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

    void editStation(String code, String name, Boolean enabled) {
        var current = found(lockStation(code));
        db.renameStation(code,label(name));
        if (enabled != null && enabled != current.enabled() && db.updateStationAvailability(code,enabled) == 0)
            db.addStationAvailability(code,enabled);
    }
    void lockFitStations(List<String> stations) {
        validStations(stations, db.stations().stream().map(Station::code).toList());
        stations.stream().sorted().forEach(db::lockStation);
    }
    void model(String code, String name, List<String> stations) {
        lockFitStations(stations);
        db.addModel(id(code), label(name));
        stations.forEach(s -> db.addModelFit(code, s));
    }
    void editModel(String code, String name, List<String> stations) {
        lockFitStations(stations);
        foundByCode(code,db.lockModel(code),Function.identity());
        db.renameModel(code,label(name));
        db.clearModelFits(code);
        stations.forEach(s -> db.addModelFit(code,s));
    }
    void fixture(String code, String model, String location, List<String> stations, String actor) {
        lockFitStations(stations);
        foundByCode(model,db.lockModel(id(model)),Function.identity());
        validStations(stations, db.modelFits().stream().filter(f -> f.owner().equals(model)).map(Fit::station).toList());
        db.addFixture(id(code), model, label(location));
        stations.forEach(s -> db.addFit(code, s));
        db.event(code, null, "IDLE", actor, "登记入库", null, "");
    }
    record Relocation(String previousLocation, String location) {}
    void relocate(String code, Relocation input, String actor) {
        var fixture = foundByCode(code,db.lockFixture(code),Fixture::code);
        conflict(!fixture.state().equals("BORROWED"), "夹具已借出，请先归还再修改存放位置");
        String location = label(input.location());
        if (location.equals(fixture.location())) return;
        conflict(fixture.location().equals(input.previousLocation()), "夹具位置已更新，请核对当前位置后再保存");
        db.relocate(code,location);
        db.logLocation(code,fixture.location(),location,actor);
    }

    Station lockStation(String code) {
        return code.equals(db.lockStation(code)) ? db.station(code) : null;
    }

    record Need(String model, int quantity) {}
    record NewJob(String code, String station, String operator, List<Need> lines) {}
    record EditJob(String station, String operator, List<Need> lines, Long revision) {}
    record OrderPlan(Job job, List<Line> lines, List<Match> matches, List<OrderChange> changes,
                     List<MatchReview> review, List<Fit> fits) {}

    void validateJob(String station, String operatorCode, List<Need> lines) {
        var destination = lockStation(id(station));
        check(destination != null && destination.enabled(), "请选择已启用的工位");
        var operator = foundByCode(operatorCode,db.lockAccount(id(operatorCode)),Account::code);
        check(operator.enabled() && operator.role().equals("OPERATOR"), "请选择已启用的操作员");
        check(lines != null && !lines.isEmpty(), "请添加需求明细");
        var knownModels = db.models().stream().map(Named::code).toList();
        var seen = new HashSet<String>();
        for (var line : lines) {
            check(line != null && knownModels.contains(line.model()) && seen.add(line.model())
                && line.quantity() >= 1 && line.quantity() <= 999, "型号须存在且不重复，数量范围 1 至 999");
        }
    }
    void createJob(NewJob input) {
        String code = id(input.code());
        validateJob(input.station(),input.operator(),input.lines());
        db.addJob(code,input.station(),input.operator());
        input.lines().forEach(l -> db.addLine(code,l.model(),l.quantity()));
    }
    void checkRevision(String code, Long revision) {
        check(revision != null, "请重新打开工单获取最新资料");
        conflict(db.revision(code) == revision, "工单资料已更新，请核对最新内容后再操作");
    }
    Job pendingJob(String code) {
        var job = foundByCode(code,db.lockJob(code),Job::code);
        conflict("PENDING".equals(job.status()), "仅可操作待分配工单，请查看最新状态");
        return job;
    }
    void editJob(String code, EditJob input, String actor) {
        var job = pendingJob(code);
        checkRevision(code,input.revision());
        validateJob(input.station(),input.operator(),input.lines());
        if (!job.operator().equals(input.operator())) db.preserveEventOwner(code,job.operator());
        db.editJob(code,input.station(),input.operator());
        db.clearLines(code);
        input.lines().forEach(l -> db.addLine(code,l.model(),l.quantity()));
        db.logJobChange(code,actor,"修改工单");
    }
    void voidJob(String code, Long revision, String actor) {
        pendingJob(code);
        checkRevision(code,revision);
        db.jobState(code,"CANCELLED");
        db.logJobChange(code,actor,"取消工单");
    }
    OrderPlan plan(String code, Account user) {
        var job = found(db.job(code));
        var lines = db.jobLines(code);
        var matches = "MANAGER".equals(user.role()) && "PENDING".equals(job.status())
            ? candidates(job,lines) : List.<Match>of();
        var review = matches.isEmpty() ? List.<MatchReview>of() : db.matchReview(code);
        var fits = review.isEmpty() ? List.<Fit>of() : db.pageFits(review.stream().map(MatchReview::code).toList());
        return new OrderPlan(job,lines,matches,db.changes(code),review,fits);
    }
    List<Match> match(String code) {
        var job = found(db.job(code));
        conflict("PENDING".equals(job.status()), "仅待分配工单可匹配夹具");
        return candidates(job,db.jobLines(code));
    }
    List<Match> candidates(Job job, List<Line> lines) {
        return lines.stream().map(l -> {
            var available = db.candidates(job.station(), l.model());
            return new Match(l.model(), l.quantity(), Math.max(0, l.quantity() - available.size()), available);
        }).toList();
    }
    void assign(String code, List<String> selected, String actor) {
        assign(code,selected,actor,0L);
    }
    void assign(String code, List<String> selected, String actor, Long revision) {
        var job = pendingJob(code);
        checkRevision(code,revision);
        var station = found(lockStation(job.station()));
        conflict(station.enabled(), "目标工位已停用，请先修改工单并选择启用的工位");
        var operator = foundByCode(job.operator(),db.lockAccount(job.operator()),Account::code);
        conflict(operator.enabled() && operator.role().equals("OPERATOR"), "指定操作员已停用或角色已变更，请先修改工单并重新指定操作员");
        check(selected != null && selected.stream().noneMatch(Objects::isNull) && new HashSet<>(selected).size() == selected.size(), "请选择不重复的实物");
        var required = new HashMap<String,Integer>();
        db.jobLines(code).forEach(l -> required.put(l.model(), l.quantity()));
        required.keySet().stream().sorted().forEach(db::lockModel);
        var actual = new HashMap<String,Integer>();
        var locked = new ArrayList<Fixture>();
        for (String fixture : selected.stream().sorted().toList()) {
            var f = foundByCode(fixture,db.lockFixture(fixture),Fixture::code);
            conflict(f.state().equals("IDLE") && required.containsKey(f.model()) && db.fitsAt(f.code(), job.station()) == 1,
                "夹具已被占用或不适配，请刷新候选清单");
            actual.merge(f.model(), 1, Integer::sum);
            locked.add(f);
        }
        conflict(actual.equals(required), "未满足整单需求，未分配任何夹具");
        locked.forEach(f -> change(f, "ALLOCATED", code, actor, "确认分配", "", f.location()));
        db.jobState(code, "ACTIVE");
    }
    void cancel(String code, String actor, Long revision) {
        var job = foundByCode(code,db.lockJob(code),Job::code);
        conflict(job.status().equals("ACTIVE"), "当前工单无法撤销分配");
        checkRevision(code,revision);
        var fixtures = db.assigned(code);
        var count = db.jobLines(code).stream().mapToInt(Line::quantity).sum();
        conflict(fixtures.size() == count && fixtures.stream().allMatch(f -> f.state().equals("ALLOCATED")), "仅可在整单领用前撤销");
        fixtures.forEach(f -> change(f, "IDLE", code, actor, "撤销分配", "", f.location()));
        db.jobState(code, "PENDING");
        db.logJobChange(code,actor,"撤销整单分配");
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
            var f = foundByCode(code,db.lockFixture(code),Fixture::code);
            boolean service = action.equals("service");
            conflict(f.state().equals(service ? "IDLE" : "MAINTENANCE"), "当前状态无法执行该操作");
            String linked = service ? null : db.lastEventOrder(code);
            change(f, service ? "MAINTENANCE" : "IDLE", linked, user.code(),
                service ? "登记送修" : "维修完成", note, service ? "维修区" : "工装库");
            return;
        }
        requireRole(user, "OPERATOR");
        check(Set.of("borrow", "return", "damaged").contains(action), "无效的业务动作");
        var job = foundByCode(input.orderCode(),db.lockJob(id(input.orderCode())),Job::code);
        if (!job.operator().equals(user.code())) throw new ResponseStatusException(FORBIDDEN, "只能办理本人负责的工单");
        var f = foundByCode(code,db.lockFixture(code),Fixture::code);
        boolean borrow = action.equals("borrow"), damaged = action.equals("damaged");
        conflict(code != null && job.code().equals(f.orderCode()) && f.state().equals(borrow ? "ALLOCATED" : "BORROWED"), "夹具状态或关联工单已变化");
        change(f, borrow ? "BORROWED" : damaged ? "MAINTENANCE" : "IDLE", job.code(), user.code(),
            borrow ? "登记领用" : damaged ? "损坏归还送修" : "完好归还", note, borrow ? "工位 " + job.station() : damaged ? "维修区" : "工装库");
        if (!borrow && db.assigned(job.code()).isEmpty()) db.jobState(job.code(), "DONE");
    }
    static String operatorScope(Account user) {
        return "OPERATOR".equals(user.role()) ? user.code() : null;
    }

    List<Event> orderHistory(String code, Account user) {
        var job = found(db.job(code));
        String operator = operatorScope(user);
        if (operator != null && !operator.equals(job.operator()))
            throw new ResponseStatusException(FORBIDDEN, "只能查看本人负责工单的流转记录");
        return db.events(null, job.code(), operator, false);
    }

    record Maintenance(Event started, Event finished, long seconds) {}
    record Allocation(String status, Event assigned, Event borrowed, Event ended) {}
    record Usage(long idleSeconds, Long currentIdleSeconds, long allocatedSeconds, long borrowedSeconds,
                 long maintenanceSeconds, LocalDateTime measuredAt) {}
    record History(List<Event> events, List<Idle> idle, List<Maintenance> maintenance, List<LocationChange> locations,
                   List<Allocation> allocations, Usage usage) {}

    private static List<Allocation> allocations(List<Event> events) {
        List<Allocation> rounds = new ArrayList<>();
        Event assigned = null;
        Event borrowed = null;
        for (int i = events.size() - 1; i >= 0; i--) {
            Event event = events.get(i);
            if (event.orderCode() == null) continue;
            if ("ALLOCATED".equals(event.toState())) {
                assigned = event;
                borrowed = null;
            } else if (assigned != null && assigned.orderCode().equals(event.orderCode())) {
                if ("BORROWED".equals(event.toState())) {
                    borrowed = event;
                } else if ("ALLOCATED".equals(event.fromState()) || "BORROWED".equals(event.fromState())) {
                    String status = "BORROWED".equals(event.fromState()) ? "RETURNED" : "REVOKED";
                    rounds.add(new Allocation(status,assigned,borrowed,event));
                    assigned = null;
                    borrowed = null;
                }
            }
        }
        if (assigned != null) rounds.add(new Allocation("ACTIVE",assigned,borrowed,null));
        Collections.reverse(rounds);
        return rounds;
    }

    History history(String code, Account user) {
        found(db.fixture(code));
        String operator = operatorScope(user);
        var events = db.events(code, null, operator, false);
        var allocations = allocations(events);
        if (operator != null) return new History(events, List.of(), List.of(), List.of(), allocations, null);
        var idle = new ArrayList<Idle>();
        var maintenance = new ArrayList<Maintenance>();
        var elapsed = new HashMap<String, Duration>();
        var now = LocalDateTime.now();
        for (int i = 0; i < events.size(); i++) {
            Event e = events.get(i);
            Event next = i == 0 ? null : events.get(i - 1);
            var end = next == null ? now : next.happened();
            var interval = FixtureStatistics.interval(e.happened(),end);
            elapsed.merge(e.toState(), interval, Duration::plus);
            long seconds = interval.getSeconds();
            if (e.toState().equals("IDLE"))
                idle.add(new Idle(e.happened(), next == null ? null : end, seconds));
            if (e.toState().equals("MAINTENANCE"))
                maintenance.add(new Maintenance(e, next, seconds));
        }
        Long currentIdle = idle.isEmpty() || idle.get(0).end() != null ? null : idle.get(0).seconds();
        var usage = new Usage(elapsed.getOrDefault("IDLE",Duration.ZERO).getSeconds(),currentIdle,
            elapsed.getOrDefault("ALLOCATED",Duration.ZERO).getSeconds(),
            elapsed.getOrDefault("BORROWED",Duration.ZERO).getSeconds(),
            elapsed.getOrDefault("MAINTENANCE",Duration.ZERO).getSeconds(),now);
        return new History(events, idle, maintenance, db.locations(code), allocations, usage);
    }
}
