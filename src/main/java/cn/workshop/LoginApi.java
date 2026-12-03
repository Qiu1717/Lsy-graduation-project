package cn.workshop;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpSession;
import java.util.Map;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api")
class LoginApi {
    private final Credentials credentials;
    private final Store store;
    LoginApi(Credentials credentials, Store store) { this.credentials = credentials; this.store = store; }
    record Login(String username, String password) {}
    record Change(String currentPassword, String newPassword) {}
    record Identity(String code, String name, String role, boolean mustChange) {}
    private Identity identity(CredentialStore.Status status) {
        var account = Workshop.found(store.account(status.code()));
        return new Identity(account.code(),account.name(),account.role(),status.mustChange());
    }
    @GetMapping("/csrf") Map<String,String> csrf(CsrfToken csrf) { return Map.of("token",csrf.getToken()); }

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
