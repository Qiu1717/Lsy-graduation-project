package cn.workshop;

import java.util.List;
import java.time.LocalDateTime;
import org.apache.ibatis.annotations.*;
import org.apache.ibatis.cursor.Cursor;
import static cn.workshop.Records.*;

@Mapper
interface Store {
    @Insert("INSERT INTO bootstrap_lock(id) VALUES (1) ON DUPLICATE KEY UPDATE id=1") void lockBootstrap();
    String ACCOUNTS = "SELECT a.code,a.name,a.role,COALESCE(v.enabled,TRUE) AS enabled FROM app_account a LEFT JOIN account_availability v ON v.code=a.code ";
    @Select(ACCOUNTS + "WHERE a.code=#{code}") Account account(String code);
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    @Select("SELECT code FROM app_account WHERE code=#{code} FOR UPDATE") String lockAccountCode(String code);
    default Account lockAccount(String code) {
        return lockAccountCode(code) == null ? null : account(code);
    }
    @Select("SELECT password_hash FROM app_account WHERE code=#{code}") String hash(String code);
    @Select(ACCOUNTS + "ORDER BY a.code") List<Account> accounts();
    @Select("""
        SELECT code,name FROM app_account WHERE code=#{operator} OR code IN (
          SELECT e.actor FROM fixture_event e
          LEFT JOIN fixture_event_owner o ON o.event_id=e.id
          LEFT JOIN work_order w ON w.code=e.order_code
          WHERE COALESCE(o.operator,w.operator)=#{operator} AND e.from_state != 'MAINTENANCE'
        ) ORDER BY code
        """)
    List<Named> visibleNames(String operator);
    @Insert("INSERT INTO app_account VALUES (#{code},#{name},#{role},#{hash})") void addAccount(String code,String name,String role,String hash);
    @Update("UPDATE app_account SET name=#{name} WHERE code=#{code}") int rename(String code,String name);
    @Update("UPDATE app_account SET role=#{role} WHERE code=#{code}") int grant(String code,String role);
    @Select("SELECT code FROM work_order WHERE operator=#{code} AND status='ACTIVE' ORDER BY code") List<String> activeOrders(String code);
    @Update("UPDATE account_availability SET enabled=#{enabled},changed_by=#{actor},changed_at=CURRENT_TIMESTAMP(6) WHERE code=#{code}")
    int updateAvailability(String code,boolean enabled,String actor);
    @Insert("INSERT INTO account_availability(code,enabled,changed_by) VALUES(#{code},#{enabled},#{actor})")
    void addAvailability(String code,boolean enabled,String actor);
    @Insert("""
        INSERT INTO account_change(account_code,actor,action_name,previous_value,next_value)
        VALUES(#{code},#{actor},#{action},#{previous},#{next})
        """)
    void logAccountChange(String code,String actor,String action,String previous,String next);
    @Select("SELECT COUNT(*) FROM account_change WHERE account_code=#{code}") long accountChangeCount(String code);
    @Select("""
        SELECT id,actor,action_name,previous_value,next_value,happened FROM account_change
        WHERE account_code=#{code} ORDER BY id DESC LIMIT #{size} OFFSET #{offset}
        """)
    List<AccountChange> accountChanges(String code,int size,long offset);
    record RecentAccountChange(long id, String accountCode, String actor, String actionName, LocalDateTime happened) {}
    @Select("SELECT id,account_code,actor,action_name,happened FROM account_change ORDER BY id DESC LIMIT 5")
    List<RecentAccountChange> recentAccountChanges();
    String STATIONS = """
        SELECT s.code,s.name,COALESCE(v.enabled,TRUE) AS enabled
        FROM station s LEFT JOIN station_availability v ON v.code=s.code
        """;
    @Select(STATIONS + " ORDER BY s.code") List<Station> stations();
    @Select(STATIONS + " WHERE s.code=#{code}") Station station(String code);
    @Options(flushCache = Options.FlushCachePolicy.TRUE)
    @Select("SELECT code FROM station WHERE code=#{code} FOR UPDATE") String lockStation(String code);
    @Select("SELECT code,name FROM fixture_model ORDER BY code") List<Named> models();
    @Select("SELECT code FROM fixture_model WHERE code=#{code} FOR UPDATE") String lockModel(String code);
    @Insert("INSERT INTO station VALUES (#{code},#{name})") void addStation(String code,String name);
    @Update("UPDATE station SET name=#{name} WHERE code=#{code}") void renameStation(String code,String name);
    @Update("UPDATE station_availability SET enabled=#{enabled} WHERE code=#{code}") int updateStationAvailability(String code,boolean enabled);
    @Insert("INSERT INTO station_availability(code,enabled) VALUES(#{code},#{enabled})") void addStationAvailability(String code,boolean enabled);
    @Insert("INSERT INTO fixture_model VALUES (#{code},#{name})") void addModel(String code,String name);
    @Insert("INSERT INTO model_station VALUES (#{model},#{station})") void addModelFit(String model,String station);
    @Update("UPDATE fixture_model SET name=#{name} WHERE code=#{code}") void renameModel(String code,String name);
    @Delete("DELETE FROM model_station WHERE model=#{code}") void clearModelFits(String code);
    @Insert("INSERT INTO fixture_station VALUES (#{fixture},#{station})") void addFit(String fixture,String station);
    @Select("SELECT model AS owner,station FROM model_station ORDER BY model,station") List<Fit> modelFits();
    String EFFECTIVE_FITS = """
        FROM fixture f JOIN fixture_station fs ON fs.fixture=f.code
        JOIN model_station ms ON ms.model=f.model AND ms.station=fs.station
        """;
    @Select("SELECT f.code AS owner,fs.station " + EFFECTIVE_FITS + " ORDER BY f.code,fs.station") List<Fit> fits();
    @Select("SELECT COUNT(*) " + EFFECTIVE_FITS + " WHERE f.code=#{fixture} AND fs.station=#{station}") int fitsAt(String fixture,String station);
    @Select("""
        <script>
        SELECT f.code AS owner,fs.station
        """ + EFFECTIVE_FITS + """
        WHERE f.code IN
        <foreach collection="codes" item="code" open="(" separator="," close=")">#{code}</foreach>
        ORDER BY f.code,fs.station
        </script>
        """) List<Fit> pageFits(List<String> codes);
    String IDLE_SINCE = """
        (CASE WHEN f.state='IDLE' THEN (
          SELECT CASE WHEN e.to_state='IDLE' THEN e.happened END
          FROM fixture_event e WHERE e.fixture=f.code ORDER BY e.id DESC LIMIT 1
        ) END)
        """;
    String LEDGER_FILTERS = """
        <where>
          <if test="model != null">AND f.model=#{model}</if>
          <if test="location != null">AND LOCATE(LOWER(#{location}),LOWER(f.location)) &gt; 0</if>
          <if test="station != null">
            AND EXISTS (
              SELECT 1 FROM fixture_station fs JOIN model_station ms ON ms.model=f.model AND ms.station=fs.station
              WHERE fs.fixture=f.code AND fs.station=#{station}
            )
          </if>
          <if test="keyword != null">
            AND (
              LOCATE(LOWER(#{keyword}),LOWER(f.code)) &gt; 0 OR LOCATE(LOWER(#{keyword}),LOWER(f.location)) &gt; 0
              OR LOCATE(LOWER(#{keyword}),LOWER(f.model)) &gt; 0 OR LOCATE(LOWER(#{keyword}),LOWER(m.name)) &gt; 0
              OR EXISTS (
                SELECT 1 FROM fixture_station fs JOIN model_station ms ON ms.model=f.model AND ms.station=fs.station
                JOIN station s ON s.code=fs.station WHERE fs.fixture=f.code
                  AND (LOCATE(LOWER(#{keyword}),LOWER(s.code)) &gt; 0 OR LOCATE(LOWER(#{keyword}),LOWER(s.name)) &gt; 0)
              )
            )
          </if>
          <if test="idleCutoff != null">AND
        """ + IDLE_SINCE + """
            &lt;= #{idleCutoff}
          </if>
          <if test="state != null">AND f.state=#{state}</if>
        </where>
        """;
    @Select("""
        <script>
        SELECT f.state,COUNT(*) AS count FROM fixture f JOIN fixture_model m ON m.code=f.model
        <bind name="state" value="null"/>
        """ + LEDGER_FILTERS + """
        GROUP BY f.state
        </script>
        """)
    List<StateCount> ledgerCounts(String keyword,String location,String model,String station,java.time.LocalDateTime idleCutoff);
    @Select("""
        <script>
        SELECT f.code,f.model,m.name AS model_name,f.location,f.state,w.code AS order_code,
        """ + IDLE_SINCE + """
        AS idle_since
        FROM fixture f JOIN fixture_model m ON m.code=f.model LEFT JOIN work_order w ON w.code=f.order_code
        <if test="operator != null">AND w.operator=#{operator}</if>
        """ + LEDGER_FILTERS + """
        ORDER BY f.code LIMIT #{size} OFFSET #{offset}
        </script>
        """)
    List<LedgerFixture> ledgerRows(String keyword,String location,String model,String station,java.time.LocalDateTime idleCutoff,
                                  String state,String operator,int size,long offset);
    @Select("""
        <script>
        SELECT f.code,f.model,m.name AS model_name,f.state AS current_state,e.to_state AS event_state,e.happened
        FROM fixture f JOIN fixture_model m ON m.code=f.model
        LEFT JOIN fixture_event e ON e.fixture=f.code
        <bind name="location" value="null"/>
        <bind name="keyword" value="null"/>
        """ + LEDGER_FILTERS + """
        ORDER BY f.model,f.code,e.id DESC
        </script>
        """)
    Cursor<UsageEvent> usageEvents(String model,String station,String state,LocalDateTime idleCutoff);
    @Select("""
        <script>
        SELECT f.code,f.model,f.location,f.state,w.code AS order_code
        FROM fixture f LEFT JOIN work_order w ON w.code=f.order_code
        <if test="operator != null">AND w.operator=#{operator}</if>
        ORDER BY f.code
        </script>
        """) List<Fixture> fixtures(String operator);
    @Select("SELECT * FROM fixture WHERE code=#{code} FOR UPDATE") Fixture lockFixture(String code);
    @Select("SELECT * FROM fixture WHERE code=#{code}") Fixture fixture(String code);
    @Insert("INSERT INTO fixture(code,model,location,state) VALUES (#{code},#{model},#{location},'IDLE')") void addFixture(String code,String model,String location);
    @Update("UPDATE fixture SET state=#{state},order_code=#{orderCode},location=#{location} WHERE code=#{code}") void change(String code,String state,String orderCode,String location);
    @Update("UPDATE fixture SET location=#{location} WHERE code=#{code}") void relocate(String code,String location);
    @Insert("INSERT INTO fixture_location_change(fixture,previous_location,location,actor) VALUES(#{code},#{previousLocation},#{location},#{actor})")
    void logLocation(String code,String previousLocation,String location,String actor);
    @Select("SELECT id,previous_location,location,actor,happened FROM fixture_location_change WHERE fixture=#{code} ORDER BY id DESC")
    List<LocationChange> locations(String code);
    @Select("SELECT f.* " + EFFECTIVE_FITS + """
        LEFT JOIN station_availability v ON v.code=fs.station
        WHERE fs.station=#{station} AND f.model=#{model} AND f.state='IDLE'
          AND COALESCE(v.enabled,TRUE)=TRUE
        ORDER BY f.code
        """) List<Fixture> candidates(String station,String model);
    @Select("SELECT f.code,f.model,f.state,f.order_code," + IDLE_SINCE + """
        AS idle_since FROM fixture f JOIN demand d ON d.model=f.model
        WHERE d.order_code=#{code} ORDER BY f.code
        """) List<MatchReview> matchReview(String code);
    @Select("<script>SELECT * FROM work_order <if test='operator != null'>WHERE operator=#{operator}</if> ORDER BY created DESC,code</script>") List<Job> jobs(String operator);
    @Select("SELECT * FROM work_order WHERE code=#{code}") Job job(String code);
    @Select("SELECT * FROM work_order WHERE code=#{code} FOR UPDATE") Job lockJob(String code);
    @Insert("INSERT INTO work_order(code,station,operator,status) VALUES (#{code},#{station},#{operator},'PENDING')") void addJob(String code,String station,String operator);
    @Update("UPDATE work_order SET station=#{station},operator=#{operator} WHERE code=#{code}") void editJob(String code,String station,String operator);
    @Delete("DELETE FROM demand WHERE order_code=#{code}") void clearLines(String code);
    @Insert("INSERT INTO work_order_change(order_code,actor,action_name) VALUES (#{code},#{actor},#{action})") void logJobChange(String code,String actor,String action);
    @Select("SELECT id,actor,action_name,happened FROM work_order_change WHERE order_code=#{code} ORDER BY id DESC") List<OrderChange> changes(String code);
    @Select("SELECT COALESCE(MAX(id),0) FROM work_order_change WHERE order_code=#{code}") long revision(String code);
    @Insert("""
        INSERT INTO fixture_event_owner(event_id,operator)
        SELECT e.id,#{operator} FROM fixture_event e
        LEFT JOIN fixture_event_owner o ON o.event_id=e.id
        WHERE e.order_code=#{code} AND o.event_id IS NULL
        """) void preserveEventOwner(String code,String operator);
    @Insert("INSERT INTO demand VALUES (#{code},#{model},#{quantity})") void addLine(String code,String model,int quantity);
    @Select("<script>SELECT * FROM demand <if test='operator != null'>WHERE order_code IN (SELECT code FROM work_order WHERE operator=#{operator})</if> ORDER BY order_code,model</script>") List<Line> lines(String operator);
    @Select("SELECT * FROM demand WHERE order_code=#{code} ORDER BY model") List<Line> jobLines(String code);
    @Update("UPDATE work_order SET status=#{status} WHERE code=#{code}") void jobState(String code,String status);
    @Select("SELECT * FROM fixture WHERE order_code=#{code} ORDER BY code FOR UPDATE") List<Fixture> assigned(String code);
    @Insert("INSERT INTO fixture_event(fixture,from_state,to_state,actor,action_name,order_code,note) VALUES (#{fixture},#{fromState},#{toState},#{actor},#{action},#{orderCode},#{note})") void event(String fixture,String fromState,String toState,String actor,String action,String orderCode,String note);
    @Select("SELECT order_code FROM fixture_event WHERE fixture=#{code} ORDER BY id DESC LIMIT 1") String lastEventOrder(String code);
    @Select("""
        <script>
        SELECT e.* FROM fixture_event e
        <where>
          <if test="fixture != null">AND e.fixture=#{fixture}</if>
          <if test="orderCode != null">AND e.order_code=#{orderCode}</if>
          <if test="operator != null">
            AND COALESCE((SELECT o.operator FROM fixture_event_owner o WHERE o.event_id=e.id),
                         (SELECT w.operator FROM work_order w WHERE w.code=e.order_code)) = #{operator}
            AND e.from_state != 'MAINTENANCE'
          </if>
        </where>
        ORDER BY e.id DESC
        <if test="recent">LIMIT 8</if>
        </script>
        """) List<Event> events(String fixture, String orderCode, String operator, boolean recent);
}
