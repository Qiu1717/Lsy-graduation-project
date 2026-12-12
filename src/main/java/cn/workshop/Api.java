package cn.workshop;

import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.server.ResponseStatusException;

import static cn.workshop.Records.*;
import static cn.workshop.Workshop.*;

@RestController
@RequestMapping("/api")
@Transactional
class Api {
    final Store db;
    final Workshop work;
    final FixtureLedger ledger;
    final FixtureStatistics statistics;
    final BCryptPasswordEncoder passwords;
    final CredentialStore security;
    final Credentials credentials;
    Api(Store db, Workshop work, FixtureLedger ledger, FixtureStatistics statistics,
        BCryptPasswordEncoder passwords, CredentialStore security, Credentials credentials) {
        this.db = db; this.work = work; this.ledger = ledger; this.statistics = statistics;
        this.passwords = passwords; this.security = security; this.credentials = credentials;
    }
    record Input(String code, String name, String role, String password, String currentPassword, String model, String location,
                 List<String> stations, List<String> fixtures) {}
    record Assignment(List<String> fixtures, Long revision) {}
    record Version(Long revision) {}
    record StationEdit(String name, Boolean enabled) {}
    record Availability(Boolean enabled, String currentPassword) {}
    record AccountEdit(String name, String currentPassword) {}
    record AccountHistory(List<AccountChange> rows, long total, int page, int size) {}
    static final Map<String,Boolean> OK = Map.of("ok", true);

    Account user(HttpSession session) {
        var code = (String)session.getAttribute("user");
        var user = code == null ? null : db.account(code);
        if (user == null || !user.enabled()) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        return user;
    }
    Account role(HttpSession session, String role) {
        var u = user(session); requireRole(u, role); return u;
    }
    Account confirmedAdmin(HttpSession session, String password) {
        var admin = role(session,"ADMIN");
        credentials.confirmAdmin(admin.code(),(Long)session.getAttribute("revision"),password);
        return admin;
    }
    void checkRevision(HttpSession session, Account account) {
        var state = security.status(account.code());
        if (state == null || !state.enabled() || !Objects.equals(session.getAttribute("revision"),state.revision()))
            throw new ResponseStatusException(HttpStatus.UNAUTHORIZED,"请重新登录");
    }
    void changeName(Account target, String inputName, String actor) {
        String name = label(inputName);
        if (target.name().equals(name)) return;
        db.rename(target.code(),name);
        db.logAccountChange(target.code(),actor,"NAME_CHANGED",target.name(),name);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/profile") Map<?,?> profile(@RequestBody Input input, HttpSession session) {
        var target = found(db.lockAccount(user(session).code()));
        checkRevision(session,target);
        changeName(target,input.name(),target.code());
        return OK;
    }
    static String validRole(String role) {
        check(role != null && Set.of("ADMIN","MANAGER","OPERATOR").contains(role), "请选择有效角色"); return role;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/accounts") Map<?,?> account(@RequestBody Input input, HttpSession session) {
        var admin = confirmedAdmin(session,input.currentPassword());
        Credentials.validateNew(input.password());
        String code = id(input.code());
        String role = validRole(input.role());
        var current = found(db.lockAccount(admin.code()));
        checkRevision(session,current);
        requireRole(current,"ADMIN");
        db.addAccount(code,label(input.name()),role,passwords.encode(input.password()));
        security.initialize(code,true);
        db.logAccountChange(code,admin.code(),"CREATED",null,role);
        return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/accounts/{code}/password") Map<?,?> reset(@PathVariable String code, @RequestBody Input input, HttpSession session) {
        var target = managedTarget(session,input.currentPassword(),code);
        String actor = (String)session.getAttribute("user");
        check(!actor.equals(target.code()),"请在个人账户中修改自己的密码");
        credentials.replace(target.code(),input.password(),true);
        db.logAccountChange(target.code(),actor,"PASSWORD_RESET",null,null);
        return OK;
    }
    Account managedTarget(HttpSession session, String password, String code) {
        var admin = confirmedAdmin(session,password);
        var target = found(db.account(code));
        // 按固定顺序锁定双方，再确认发起人仍有权限，防止两名管理员同时停用对方。
        List.of(admin.code(),target.code()).stream().distinct().sorted().forEach(db::lockAccountCode);
        var current = role(session,"ADMIN");
        checkRevision(session,current);
        return found(db.account(target.code()));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/accounts/{code}/profile") Map<?,?> editAccount(@PathVariable String code, @RequestBody AccountEdit input, HttpSession session) {
        var target = managedTarget(session,input.currentPassword(),code);
        changeName(target,input.name(),(String)session.getAttribute("user"));
        return OK;
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/accounts/{code}/history")
    AccountHistory accountHistory(@PathVariable String code, @RequestParam(defaultValue="1") int page, HttpSession session) {
        role(session,"ADMIN");
        var target = found(db.account(code));
        check(page > 0,"页码须为正整数");
        int size = 10;
        long total = db.accountChangeCount(target.code());
        int current = (int)Math.min(page,Math.max(1,(total + size - 1) / size));
        return new AccountHistory(db.accountChanges(target.code(),size,(current - 1L) * size),total,current,size);
    }
    void requireReleased(Account target) {
        if (!target.role().equals("OPERATOR")) return;
        var active = db.activeOrders(target.code());
        conflict(active.isEmpty(), "该操作员仍有待领或未归还的夹具，关联工单为 " + String.join("、",active));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/accounts/{code}/role") Map<?,?> grant(@PathVariable String code, @RequestBody Input input, HttpSession session) {
        var target = managedTarget(session,input.currentPassword(),code);
        String actor = (String)session.getAttribute("user");
        check(!actor.equals(target.code()), "请使用其他管理员账号调整本账号角色");
        String role = validRole(input.role());
        if (!target.role().equals(role)) {
            requireReleased(target);
            db.grant(target.code(), role);
            security.revokeSessions(target.code());
            db.logAccountChange(target.code(),actor,"ROLE_CHANGED",target.role(),role);
        }
        return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/accounts/{code}/availability") Map<?,?> availability(@PathVariable String code, @RequestBody Availability input, HttpSession session) {
        var target = managedTarget(session,input.currentPassword(),code);
        String actor = (String)session.getAttribute("user");
        check(!actor.equals(target.code()), "请使用其他管理员账号调整本账号状态");
        check(input.enabled() != null,"请选择账号状态");
        if (target.enabled() == input.enabled()) return OK;
        if (!input.enabled()) requireReleased(target);
        if (db.updateAvailability(target.code(),input.enabled(),actor) == 0)
            db.addAvailability(target.code(),input.enabled(),actor);
        security.revokeSessions(target.code());
        db.logAccountChange(target.code(),actor,input.enabled() ? "ENABLED" : "DISABLED",null,null);
        return OK;
    }

    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/workspace") Map<String,Object> workspace(HttpSession session) {
        var u = user(session);
        var result = new LinkedHashMap<String,Object>();
        String operator = operatorScope(u);
        result.put("user",u); result.put("fixtures",db.fixtures(operator)); result.put("stations",db.stations());
        result.put("models",db.models()); result.put("modelFits",db.modelFits()); result.put("fits",db.fits());
        result.put("orders",db.jobs(operator)); result.put("lines",db.lines(operator)); result.put("recent",db.events(null,null,operator,true));
        result.put("accounts",operator == null ? db.accounts() : db.visibleNames(operator));
        if ("ADMIN".equals(u.role())) result.put("accountChanges",db.recentAccountChanges());
        return result;
    }
    @PostMapping("/stations") Map<?,?> station(@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); db.addStation(id(input.code()),label(input.name())); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/stations/{code}") Map<?,?> editStation(@PathVariable String code,@RequestBody StationEdit input,HttpSession s) {
        role(s,"MANAGER"); work.editStation(code,input.name(),input.enabled()); return OK;
    }
    @PostMapping("/models") Map<?,?> model(@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); work.model(input.code(),input.name(),input.stations()); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/models/{code}") Map<?,?> editModel(@PathVariable String code,@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); work.editModel(code,input.name(),input.stations()); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/fixtures") Map<?,?> fixture(@RequestBody Input input,HttpSession s) {
        var u = role(s,"MANAGER"); work.fixture(input.code(),input.model(),input.location(),input.stations(),u.code()); return OK;
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/fixtures/{code}/history") Workshop.History history(@PathVariable String code,HttpSession s) {
        return work.history(code,user(s));
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/fixture-statistics")
    FixtureStatistics.Result fixtureStatistics(HttpSession session, @RequestParam(required=false) String model,
                                               @RequestParam(required=false) String station,
                                               @RequestParam(required=false) String state,
                                               @RequestParam(defaultValue="0") int idleDays) {
        if (operatorScope(user(session)) != null)
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"夹具统计仅供管理人员查看");
        return statistics.report(model,station,state,idleDays);
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/fixtures")
    FixtureLedger.Result fixtures(HttpSession session, @RequestParam(required=false) String keyword,
                                  @RequestParam(required=false) String location,
                                  @RequestParam(required=false) String model, @RequestParam(required=false) String station,
                                  @RequestParam(required=false) String state, @RequestParam(defaultValue="0") int idleDays,
                                  @RequestParam(defaultValue="1") int page, @RequestParam(defaultValue="12") int size) {
        return ledger.search(user(session), keyword, location, model, station, state, idleDays, page, size);
    }
    @PostMapping("/fixtures/{code}/location") Map<?,?> relocate(@PathVariable String code,@RequestBody Workshop.Relocation input,HttpSession s) {
        work.relocate(code,input,role(s,"MANAGER").code()); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/fixtures/{code}/actions") Map<?,?> action(@PathVariable String code,@RequestBody Workshop.Action input,HttpSession s) {
        work.action(code,input,user(s)); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/orders") Map<?,?> order(@RequestBody Workshop.NewJob input,HttpSession s) {
        role(s,"MANAGER"); work.createJob(input); return OK;
    }
    @Transactional(isolation=Isolation.REPEATABLE_READ, readOnly=true)
    @GetMapping("/orders/{code}/plan") Workshop.OrderPlan plan(@PathVariable String code,HttpSession s) {
        var u = user(s);
        if ("OPERATOR".equals(u.role())) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"需要管理人员权限");
        return work.plan(code,u);
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/orders/{code}/edit") Map<?,?> edit(@PathVariable String code,@RequestBody Workshop.EditJob input,HttpSession s) {
        work.editJob(code,input,role(s,"MANAGER").code()); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/orders/{code}/void") Map<?,?> voidJob(@PathVariable String code,@RequestBody Version input,HttpSession s) {
        work.voidJob(code,input.revision(),role(s,"MANAGER").code()); return OK;
    }
    @GetMapping("/orders/{code}/match") List<Match> match(@PathVariable String code,HttpSession s) {
        role(s,"MANAGER"); return work.match(code);
    }
    @GetMapping("/orders/{code}/history") List<Event> orderHistory(@PathVariable String code,HttpSession s) {
        return work.orderHistory(code,user(s));
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/orders/{code}/assign") Map<?,?> assign(@PathVariable String code,@RequestBody Assignment input,HttpSession s) {
        work.assign(code,input.fixtures(),role(s,"MANAGER").code(),input.revision()); return OK;
    }
    @Transactional(isolation=Isolation.READ_COMMITTED)
    @PostMapping("/orders/{code}/cancel") Map<?,?> cancel(@PathVariable String code,@RequestBody Version input,HttpSession s) {
        work.cancel(code,role(s,"MANAGER").code(),input.revision()); return OK;
    }
}

@RestControllerAdvice
class ApiErrors {
    @ExceptionHandler(ResponseStatusException.class)
    ResponseEntity<?> status(ResponseStatusException ex) {
        return ResponseEntity.status(ex.getStatusCode()).body(Map.of("message", Objects.toString(ex.getReason(),"请求失败")));
    }
    @ExceptionHandler(DuplicateKeyException.class)
    ResponseEntity<?> duplicate() {
        return ResponseEntity.status(409).body(Map.of("message","编号已存在，请使用其他编号"));
    }
}
