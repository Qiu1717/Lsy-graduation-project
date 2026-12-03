package cn.workshop;

import java.util.List;
import org.apache.ibatis.annotations.*;
import static cn.workshop.Records.*;

@Mapper
interface Store {
    @Select("SELECT code,name,role FROM app_account WHERE code=#{code}") Account account(String code);
    @Select("SELECT password_hash FROM app_account WHERE code=#{code}") String hash(String code);
    @Select("SELECT code,name,role FROM app_account ORDER BY code") List<Account> accounts();
    @Insert("INSERT INTO app_account VALUES (#{code},#{name},#{role},#{hash})") void addAccount(String code,String name,String role,String hash);
    @Update("UPDATE app_account SET name=#{name} WHERE code=#{code}") int rename(String code,String name);
    @Update("UPDATE app_account SET role=#{role} WHERE code=#{code}") int grant(String code,String role);
    @Select("SELECT COUNT(*) FROM work_order WHERE operator=#{code} AND status<>'DONE'") int pendingOwner(String code);
    @Select("SELECT code,name FROM station ORDER BY code") List<Named> stations();
    @Select("SELECT code,name FROM fixture_model ORDER BY code") List<Named> models();
    @Insert("INSERT INTO station VALUES (#{code},#{name})") void addStation(String code,String name);
    @Update("UPDATE station SET name=#{name} WHERE code=#{code}") int renameStation(String code,String name);
    @Insert("INSERT INTO fixture_model VALUES (#{code},#{name})") void addModel(String code,String name);
    @Insert("INSERT INTO model_station VALUES (#{model},#{station})") void addModelFit(String model,String station);
    @Insert("INSERT INTO fixture_station VALUES (#{fixture},#{station})") void addFit(String fixture,String station);
    @Select("SELECT model AS owner,station FROM model_station ORDER BY model,station") List<Fit> modelFits();
    @Select("SELECT fixture AS owner,station FROM fixture_station ORDER BY fixture,station") List<Fit> fits();
    @Select("SELECT COUNT(*) FROM fixture_station WHERE fixture=#{fixture} AND station=#{station}") int fitsAt(String fixture,String station);
    @Select("SELECT * FROM fixture ORDER BY code") List<Fixture> fixtures();
    @Select("SELECT * FROM fixture WHERE code=#{code} FOR UPDATE") Fixture lockFixture(String code);
    @Select("SELECT * FROM fixture WHERE code=#{code}") Fixture fixture(String code);
    @Insert("INSERT INTO fixture(code,model,location,state) VALUES (#{code},#{model},#{location},'IDLE')") void addFixture(String code,String model,String location);
    @Update("UPDATE fixture SET state=#{state},order_code=#{orderCode},location=#{location} WHERE code=#{code}") void change(String code,String state,String orderCode,String location);
    @Select("SELECT f.* FROM fixture f JOIN fixture_station s ON s.fixture=f.code WHERE s.station=#{station} AND f.model=#{model} AND f.state='IDLE' ORDER BY f.code") List<Fixture> candidates(String station,String model);
    @Select("SELECT * FROM work_order ORDER BY created DESC,code") List<Job> jobs();
    @Select("SELECT * FROM work_order WHERE code=#{code}") Job job(String code);
    @Select("SELECT * FROM work_order WHERE code=#{code} FOR UPDATE") Job lockJob(String code);
    @Insert("INSERT INTO work_order(code,station,operator,status) VALUES (#{code},#{station},#{operator},'PENDING')") void addJob(String code,String station,String operator);
    @Insert("INSERT INTO demand VALUES (#{code},#{model},#{quantity})") void addLine(String code,String model,int quantity);
    @Select("SELECT * FROM demand ORDER BY order_code,model") List<Line> lines();
    @Select("SELECT * FROM demand WHERE order_code=#{code} ORDER BY model") List<Line> jobLines(String code);
    @Update("UPDATE work_order SET status=#{status} WHERE code=#{code}") void jobState(String code,String status);
    @Select("SELECT * FROM fixture WHERE order_code=#{code} ORDER BY code FOR UPDATE") List<Fixture> assigned(String code);
    @Insert("INSERT INTO fixture_event(fixture,from_state,to_state,actor,action_name,order_code,note) VALUES (#{fixture},#{fromState},#{toState},#{actor},#{action},#{orderCode},#{note})") void event(String fixture,String fromState,String toState,String actor,String action,String orderCode,String note);
    @Select("SELECT * FROM fixture_event WHERE fixture=#{code} ORDER BY id DESC") List<Event> history(String code);
    @Select("SELECT * FROM fixture_event ORDER BY id DESC LIMIT 8") List<Event> recent();
}
