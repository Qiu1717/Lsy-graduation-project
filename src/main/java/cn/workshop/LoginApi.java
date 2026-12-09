package cn.workshop;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class LoginApi {
    private final Credentials credentials;
    private final Store store;
    private final boolean demoShortcuts;
    LoginApi(Credentials credentials, Store store,
             @Value("${fixture.login.demo.shortcuts:false}") boolean demoShortcuts,
             @Value("${fixture.bootstrap.mode:demo}") String bootstrapMode) {
        this.credentials = credentials;
        this.store = store;
        this.demoShortcuts = demoShortcuts && "demo".equals(bootstrapMode);
    }
    record Login(String username, String password) {}
    record Change(String currentPassword, String newPassword) {}
    record Identity(String code, String name, String role, boolean mustChange) {}
    record DemoAccount(String code, String role) {}
    private Identity identity(CredentialStore.Status status) {
        var account = Workshop.found(store.account(status.code()));
        return new Identity(account.code(),account.name(),account.role(),status.mustChange());
    }
    @GetMapping("/csrf") Map<String,String> csrf(CsrfToken csrf) { return Map.of("token",csrf.getToken()); }
    @GetMapping("/login-options")
    List<DemoAccount> loginOptions() {
        if (!demoShortcuts) return List.of();
        return Seed.BUILT_INS.stream().map(store::account).filter(Objects::nonNull)
            .filter(Records.Account::enabled)
            .map(account -> new DemoAccount(account.code(),account.role())).toList();
    }

    @PostMapping("/login") Identity login(@RequestBody Login data, HttpServletRequest request) {
        var state = credentials.login(data.username(),data.password());
        var previous = request.getSession(false);
        if (previous != null) previous.invalidate();
        var session = request.getSession(true);
        session.setAttribute("user",state.code());
        session.setAttribute("revision",state.revision());
        return identity(state);
    }

    @GetMapping("/me") Identity me(Authentication auth) {
        return identity((CredentialStore.Status)auth.getPrincipal());
    }
    @PostMapping("/password") Map<?,?> change(@RequestBody Change data, Authentication auth, HttpSession session) {
        var state = (CredentialStore.Status)auth.getPrincipal();
        credentials.change(state.code(),state.revision(),data.currentPassword(),data.newPassword());
        session.invalidate();
        return Api.OK;
    }
    @PostMapping("/logout") Map<?,?> logout(HttpSession session) { session.invalidate(); return Api.OK; }
}
