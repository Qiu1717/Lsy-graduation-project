package cn.workshop;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import org.apache.ibatis.annotations.*;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.web.server.ResponseStatusException;

@Mapper
interface CredentialStore {
    record Status(String code, long revision, boolean mustChange, boolean enabled) {}
    record Locked(String code, String passwordHash, long revision, boolean mustChange, int failures, long lockedUntil, boolean enabled) {}

    @Select("SELECT s.code,s.revision,s.must_change,COALESCE(v.enabled,TRUE) AS enabled FROM account_security s LEFT JOIN account_availability v ON v.code=s.code WHERE s.code=#{code}")
    Status status(String code);
    @Select("""
        SELECT a.code,a.password_hash,s.revision,s.must_change,s.failures,s.locked_until,COALESCE(v.enabled,TRUE) AS enabled
        FROM app_account a JOIN account_security s ON a.code=s.code
        LEFT JOIN account_availability v ON v.code=a.code WHERE a.code=#{code} FOR UPDATE
        """)
    Locked lock(String code);
    @Insert("INSERT INTO account_security(code,must_change) VALUES(#{code},#{mustChange})")
    void initialize(String code, boolean mustChange);
    @Update("UPDATE account_security SET failures=#{count},locked_until=#{until} WHERE code=#{code}")
    void attempts(String code, int count, long until);
    @Update("UPDATE app_account SET password_hash=#{hash} WHERE code=#{code}")
    void hash(String code, String hash);
    @Update("UPDATE account_security SET revision=revision+1,must_change=#{mustChange},failures=0,locked_until=0 WHERE code=#{code}")
    void rotate(String code, boolean mustChange);
    @Update("UPDATE account_security SET revision=revision+1 WHERE code=#{code}")
    void revokeSessions(String code);
}

@Service
class Credentials {
    private static final int MAX_FAILURES = 5;
    private static final long PAUSE = Duration.ofMinutes(15).toMillis();
    private final CredentialStore db;
    private final Store accounts;
    private final BCryptPasswordEncoder bcrypt;
    private final String dummyHash;

    Credentials(CredentialStore db, Store accounts, BCryptPasswordEncoder bcrypt) {
        this.db = db;
        this.accounts = accounts;
        this.bcrypt = bcrypt;
        this.dummyHash = bcrypt.encode(UUID.randomUUID().toString());
    }

    static void validateNew(String password) {
        Workshop.check(password != null && !password.isBlank() && password.codePointCount(0,password.length()) >= 15
            && fitsBcrypt(password), "新密码至少 15 个字符，UTF-8 编码后最多 72 字节");
    }

    private static boolean fitsBcrypt(String value) {
        return value != null && value.length() <= 72 && value.getBytes(StandardCharsets.UTF_8).length <= 72;
    }

    private static ResponseStatusException rejected() {
        return new ResponseStatusException(HttpStatus.UNAUTHORIZED, "账号或密码有误，或登录暂时受限");
    }

    private CredentialStore.Locked verify(String code, String supplied) {
        CredentialStore.Locked row = code != null && code.matches("[A-Za-z0-9_-]{1,40}")
            && accounts.lockAccountCode(code) != null ? db.lock(code) : null;
        long now = System.currentTimeMillis();
        if (row != null && row.lockedUntil() > now) throw rejected();
        boolean valid = fitsBcrypt(supplied) && bcrypt.matches(supplied, row == null ? dummyHash : row.passwordHash());
        if (row == null) throw rejected();
        if (!valid) {
            int count = row.lockedUntil() > 0 ? 1 : row.failures() + 1;
            db.attempts(row.code(), count, count >= MAX_FAILURES ? now + PAUSE : 0);
            throw rejected();
        }
        if (row.failures() != 0) db.attempts(row.code(), 0, 0);
        if (!row.enabled()) throw new ResponseStatusException(HttpStatus.FORBIDDEN,"账号已停用，请联系系统管理员");
        return row;
    }

    // 登录失败时也需要保存失败次数。
    @Transactional(noRollbackFor = ResponseStatusException.class)
    public CredentialStore.Status login(String code, String password) {
        var row = verify(code, password);
        return new CredentialStore.Status(row.code(), row.revision(), row.mustChange(), row.enabled());
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW, noRollbackFor = ResponseStatusException.class)
    public void confirmAdmin(String code, long revision, String password) {
        try {
            if (verify(code,password).revision() != revision) throw rejected();
        } catch (ResponseStatusException e) {
            throw new ResponseStatusException(HttpStatus.FORBIDDEN,"管理员密码校验失败，或账号暂时受限");
        }
    }

    @Transactional(noRollbackFor = ResponseStatusException.class)
    public void change(String code, long revision, String current, String next) {
        validateNew(next);
        Workshop.check(!next.equals(current), "新密码须与当前密码不同");
        var row = verify(code, current);
        if (row.revision() != revision) throw rejected();
        replace(code, next, false);
    }

    @Transactional
    public void replace(String code, String next, boolean temporary) {
        validateNew(next);
        Workshop.found(accounts.lockAccountCode(code));
        Workshop.found(db.lock(code));
        db.hash(code, bcrypt.encode(next));
        db.rotate(code, temporary);
    }
}
