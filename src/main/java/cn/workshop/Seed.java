package cn.workshop;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

@Component
class Seed implements CommandLineRunner {
    private static final List<String> BUILT_INS = List.of("admin","manager","operator");
    final Store db; final Workshop work; final BCryptPasswordEncoder passwords; final CredentialStore security;
    Seed(Store db, Workshop work, BCryptPasswordEncoder passwords, CredentialStore security) {
        this.db = db; this.work = work; this.passwords = passwords; this.security = security;
    }
    private String initialHash(String code) {
        if (!BUILT_INS.contains(code)) return passwords.encode(UUID.randomUUID().toString());
        String value = System.getenv("FIXTURE_INITIAL_" + code.toUpperCase(Locale.ROOT));
        if (value == null) throw new IllegalStateException("初始化账号请使用本地启动脚本，或分别提供三个账号的临时口令");
        Credentials.validateNew(value);
        for (String other : BUILT_INS) {
            if (!other.equals(code) && value.equals(System.getenv("FIXTURE_INITIAL_" + other.toUpperCase(Locale.ROOT))))
                throw new IllegalStateException("内置账号必须分别使用不同的临时口令");
        }
        return passwords.encode(value);
    }
    private void addBuiltIn(String code, String name, String role) {
        db.addAccount(code,name,role,initialHash(code));
        security.initialize(code,true);
    }
    @Override @Transactional
    public void run(String... args) {
        var existing = db.accounts();
        if (!existing.isEmpty()) {
            for (var account : existing) {
                if (security.status(account.code()) != null) continue;
                boolean shared = passwords.matches("Demo1234", db.hash(account.code()));
                if (shared) security.hash(account.code(), initialHash(account.code()));
                security.initialize(account.code(),shared);
            }
            return;
        }
        addBuiltIn("admin","系统管理员","ADMIN");
        addBuiltIn("manager","林工","MANAGER");
        addBuiltIn("operator","周师傅","OPERATOR");
        db.addStation("A","精密加工"); db.addStation("B","装配定位"); db.addStation("C","尺寸检测");
        work.model("M","精密定位夹具",List.of("A","B"));
        work.model("J","装配压紧夹具",List.of("B"));
        work.model("T","检验定位夹具",List.of("C"));
        work.fixture("F-01","M","工装库 · 01 架",List.of("A"),"manager");
        work.fixture("F-02","M","工装库 · 01 架",List.of("A"),"manager");
        work.fixture("F-03","M","工装库 · 02 架",List.of("B"),"manager");
        work.fixture("F-04","J","工装库 · 02 架",List.of("B"),"manager");
        work.fixture("F-05","J","工装库 · 02 架",List.of("B"),"manager");
        work.fixture("F-06","T","工装库 · 03 架",List.of("C"),"manager");
        work.fixture("F-07","T","工装库 · 03 架",List.of("C"),"manager");
        work.fixture("F-08","T","工装库 · 03 架",List.of("C"),"manager");
        work.action("F-02",new Workshop.Action("service",null,"定位销磨损，待更换"),db.account("manager"));
        work.createJob(new Workshop.NewJob("WO-003","C","operator",List.of(new Workshop.Need("T",1))));
        work.assign("WO-003",List.of("F-06"),"manager");
        work.action("F-06",new Workshop.Action("borrow","WO-003","首件检验"),db.account("operator"));
        work.createJob(new Workshop.NewJob("WO-002","B","operator",List.of(new Workshop.Need("J",1))));
        work.assign("WO-002",List.of("F-04"),"manager");
        work.createJob(new Workshop.NewJob("WO-001","A","operator",List.of(new Workshop.Need("M",1))));
    }
}
