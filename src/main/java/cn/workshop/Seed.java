package cn.workshop;

import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.boot.CommandLineRunner;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.transaction.annotation.Isolation;

@Component
class Seed implements CommandLineRunner {
    static final List<String> BUILT_INS = List.of("admin","manager","operator");
    private final String bootstrapMode;
    final Store db; final Workshop work; final BCryptPasswordEncoder passwords; final CredentialStore security;
    Seed(Store db, Workshop work, BCryptPasswordEncoder passwords, CredentialStore security,
         @Value("${fixture.bootstrap.mode:demo}") String bootstrapMode) {
        this.db = db; this.work = work; this.passwords = passwords; this.security = security;
        this.bootstrapMode = bootstrapMode;
    }
    private String initialHash(String code, List<String> accounts) {
        if (!BUILT_INS.contains(code)) return passwords.encode(UUID.randomUUID().toString());
        String envName = "FIXTURE_INITIAL_" + code.toUpperCase(Locale.ROOT);
        String value = System.getenv(envName);
        if (value == null) throw new IllegalStateException("初始化账号需要提供 " + envName);
        Credentials.validateNew(value);
        for (String other : accounts) {
            if (!other.equals(code) && value.equals(System.getenv("FIXTURE_INITIAL_" + other.toUpperCase(Locale.ROOT))))
                throw new IllegalStateException("内置账号必须分别使用不同的临时口令");
        }
        return passwords.encode(value);
    }
    private void addBuiltIn(String code, String name, String role, List<String> accounts) {
        db.addAccount(code,name,role,initialHash(code,accounts));
        security.initialize(code,true);
    }
    @Override @Transactional(isolation=Isolation.READ_COMMITTED)
    public void run(String... args) {
        if (!List.of("demo","empty").contains(bootstrapMode))
            throw new IllegalStateException("FIXTURE_BOOTSTRAP_MODE 只接受 demo 或 empty");
        // 多个实例启动时由同一条数据库记录串行化初始化。
        db.lockBootstrap();
        var existing = db.accounts();
        if (!existing.isEmpty()) {
            for (var account : existing) {
                if (security.status(account.code()) != null) continue;
                boolean shared = passwords.matches("Demo1234", db.hash(account.code()));
                if (shared) security.hash(account.code(), initialHash(account.code(),BUILT_INS));
                security.initialize(account.code(),shared);
            }
            return;
        }
        if ("empty".equals(bootstrapMode)) {
            addBuiltIn("admin","系统管理员","ADMIN",List.of("admin"));
            return;
        }
        addBuiltIn("admin","系统管理员","ADMIN",BUILT_INS);
        addBuiltIn("manager","林工","MANAGER",BUILT_INS);
        addBuiltIn("operator","周师傅","OPERATOR",BUILT_INS);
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
