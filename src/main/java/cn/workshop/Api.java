package cn.workshop;

import jakarta.servlet.http.HttpSession;
import java.util.*;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.*;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.transaction.annotation.Transactional;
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
    final BCryptPasswordEncoder passwords;
    final CredentialStore security;
    final Credentials credentials;
    Api(Store db, Workshop work, BCryptPasswordEncoder passwords, CredentialStore security, Credentials credentials) {
        this.db = db; this.work = work; this.passwords = passwords; this.security = security; this.credentials = credentials;
    }
    record Input(String code, String name, String role, String password, String currentPassword, String model, String location,
                 List<String> stations, List<String> fixtures) {}
    static final Map<String,Boolean> OK = Map.of("ok", true);

    Account user(HttpSession session) {
        var code = (String)session.getAttribute("user");
        var user = code == null ? null : db.account(code);
        if (user == null) throw new ResponseStatusException(HttpStatus.UNAUTHORIZED, "请先登录");
        return user;
    }
    Account role(HttpSession session, String role) {
        var u = user(session); requireRole(u, role); return u;
    }
    Account confirmedAdmin(HttpSession session, Input input) {
        var admin = role(session,"ADMIN");
        credentials.confirmAdmin(admin.code(),(Long)session.getAttribute("revision"),input.currentPassword());
        return admin;
    }
    @PostMapping("/profile") Map<?,?> profile(@RequestBody Input input, HttpSession session) {
        db.rename(user(session).code(), label(input.name())); return OK;
    }
    static String validRole(String role) {
        check(role != null && Set.of("ADMIN","MANAGER","OPERATOR").contains(role), "请选择有效角色"); return role;
    }
    @PostMapping("/accounts") Map<?,?> account(@RequestBody Input input, HttpSession session) {
        confirmedAdmin(session,input);
        Credentials.validateNew(input.password());
        db.addAccount(id(input.code()), label(input.name()), validRole(input.role()), passwords.encode(input.password()));
        security.initialize(input.code(),true);
        return OK;
    }
    @PostMapping("/accounts/{code}/password") Map<?,?> reset(@PathVariable String code, @RequestBody Input input, HttpSession session) {
        var admin = confirmedAdmin(session,input);
        var target = found(db.account(code));
        check(!admin.code().equals(target.code()),"请在个人账户中修改自己的密码");
        credentials.replace(target.code(),input.password(),true);
        return OK;
    }
    @PostMapping("/accounts/{code}/role") Map<?,?> grant(@PathVariable String code, @RequestBody Input input, HttpSession session) {
        var u = confirmedAdmin(session,input);
        var target = found(db.account(code));
        check(!u.code().equals(target.code()), "请使用其他管理员账号调整本账号角色");
        String role = validRole(input.role());
        conflict(!target.role().equals("OPERATOR") || role.equals("OPERATOR") || db.pendingOwner(code) == 0, "该操作员仍有未完成工单");
        if (!target.role().equals(role)) { db.grant(code, role); security.revokeSessions(target.code()); }
        return OK;
    }

    @GetMapping("/workspace") Map<String,Object> workspace(HttpSession session) {
        var u = user(session);
        var result = new LinkedHashMap<String,Object>();
        result.put("user",u); result.put("fixtures",db.fixtures()); result.put("stations",db.stations());
        result.put("models",db.models()); result.put("modelFits",db.modelFits()); result.put("fits",db.fits());
        result.put("orders",db.jobs()); result.put("lines",db.lines()); result.put("recent",db.recent());
        result.put("accounts",db.accounts());
        return result;
    }
    @PostMapping("/stations") Map<?,?> station(@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); db.addStation(id(input.code()),label(input.name())); return OK;
    }
    @PostMapping("/stations/{code}") Map<?,?> renameStation(@PathVariable String code,@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); check(db.renameStation(code,label(input.name())) == 1, "工位不存在"); return OK;
    }
    @PostMapping("/models") Map<?,?> model(@RequestBody Input input,HttpSession s) {
        role(s,"MANAGER"); work.model(input.code(),input.name(),input.stations()); return OK;
    }
    @PostMapping("/fixtures") Map<?,?> fixture(@RequestBody Input input,HttpSession s) {
        var u = role(s,"MANAGER"); work.fixture(input.code(),input.model(),input.location(),input.stations(),u.code()); return OK;
    }
    @GetMapping("/fixtures/{code}/history") Workshop.History history(@PathVariable String code,HttpSession s) {
        user(s); return work.history(code);
    }
    @PostMapping("/fixtures/{code}/actions") Map<?,?> action(@PathVariable String code,@RequestBody Workshop.Action input,HttpSession s) {
        work.action(code,input,user(s)); return OK;
    }
    @PostMapping("/orders") Map<?,?> order(@RequestBody Workshop.NewJob input,HttpSession s) {
        role(s,"MANAGER"); work.createJob(input); return OK;
    }
    @GetMapping("/orders/{code}/match") List<Match> match(@PathVariable String code,HttpSession s) {
        role(s,"MANAGER"); return work.match(code);
    }
    @PostMapping("/orders/{code}/assign") Map<?,?> assign(@PathVariable String code,@RequestBody Input input,HttpSession s) {
        work.assign(code,input.fixtures(),role(s,"MANAGER").code()); return OK;
    }
    @PostMapping("/orders/{code}/cancel") Map<?,?> cancel(@PathVariable String code,HttpSession s) {
        work.cancel(code,role(s,"MANAGER").code()); return OK;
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
