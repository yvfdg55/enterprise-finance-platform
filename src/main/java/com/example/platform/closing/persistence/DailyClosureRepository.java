package com.example.platform.closing.persistence;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.closing.domain.DailyClosureRunRecord;
import com.example.platform.closing.domain.DailyClosureStepRecord;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class DailyClosureRepository {
    private final JdbcTemplate jdbc;
    public DailyClosureRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public DailyClosureRunRecord create(LocalDate date, Instant cutoff, UUID actor) {
        UUID id = UUID.randomUUID();
        jdbc.update("INSERT INTO daily_closure_runs(run_id,business_date,timezone,cutoff_at,status,created_by_user_id) VALUES(?,?,?,?,'REQUESTED',?) ON CONFLICT(business_date) DO NOTHING", id, Date.valueOf(date), "Africa/Cairo", Timestamp.from(cutoff), actor);
        return findByDate(date, false).orElseThrow();
    }

    @Transactional(readOnly = true)
    public Optional<DailyClosureRunRecord> find(UUID id, boolean lock) {
        return query("SELECT * FROM daily_closure_runs WHERE run_id=?" + (lock ? " FOR UPDATE" : ""), id);
    }
    @Transactional(readOnly = true)
    public Optional<DailyClosureRunRecord> findByDate(LocalDate date, boolean lock) {
        return query("SELECT * FROM daily_closure_runs WHERE business_date=?" + (lock ? " FOR UPDATE" : ""), Date.valueOf(date));
    }
    private Optional<DailyClosureRunRecord> query(String sql, Object... args) {
        return jdbc.query(sql, (rs,row) -> new DailyClosureRunRecord(rs.getObject("run_id",UUID.class),rs.getDate("business_date").toLocalDate(),rs.getString("timezone"),rs.getTimestamp("cutoff_at").toInstant(),rs.getString("status"),rs.getInt("attempt_count"),rs.getTimestamp("started_at")==null?null:rs.getTimestamp("started_at").toInstant(),rs.getTimestamp("completed_at")==null?null:rs.getTimestamp("completed_at").toInstant(),rs.getString("failure_code"),steps(rs.getObject("run_id",UUID.class))), args).stream().findFirst();
    }
    private List<DailyClosureStepRecord> steps(UUID runId) { return jdbc.query("SELECT * FROM daily_closure_steps WHERE run_id=? ORDER BY step_code", (rs,row)->new DailyClosureStepRecord(rs.getObject("step_id",UUID.class),rs.getObject("run_id",UUID.class),rs.getString("step_code"),rs.getString("status"),rs.getInt("attempt_count"),rs.getTimestamp("started_at")==null?null:rs.getTimestamp("started_at").toInstant(),rs.getTimestamp("completed_at")==null?null:rs.getTimestamp("completed_at").toInstant(),rs.getString("failure_code"),rs.getString("evidence")), runId); }
    @Transactional public void start(UUID id) { jdbc.update("UPDATE daily_closure_runs SET status='RUNNING',attempt_count=attempt_count+1,started_at=COALESCE(started_at,CURRENT_TIMESTAMP),updated_at=CURRENT_TIMESTAMP WHERE run_id=? AND status IN ('REQUESTED','FAILED')", id); }
    @Transactional public void complete(UUID id) { jdbc.update("UPDATE daily_closure_runs SET status='COMPLETED',completed_at=CURRENT_TIMESTAMP,updated_at=CURRENT_TIMESTAMP WHERE run_id=?", id); }
    @Transactional public void fail(UUID id, String code) { jdbc.update("UPDATE daily_closure_runs SET status='FAILED',completed_at=CURRENT_TIMESTAMP,failure_code=?,updated_at=CURRENT_TIMESTAMP WHERE run_id=?", code,id); }
    @Transactional public void startStep(UUID runId, String code) { jdbc.update("INSERT INTO daily_closure_steps(step_id,run_id,step_code,status,attempt_count,started_at) VALUES(?,?,?,'RUNNING',1,CURRENT_TIMESTAMP) ON CONFLICT(run_id,step_code) DO UPDATE SET status=CASE WHEN daily_closure_steps.status='COMPLETED' THEN 'COMPLETED' ELSE 'RUNNING' END,attempt_count=CASE WHEN daily_closure_steps.status='COMPLETED' THEN daily_closure_steps.attempt_count ELSE daily_closure_steps.attempt_count+1 END,started_at=CASE WHEN daily_closure_steps.status='COMPLETED' THEN daily_closure_steps.started_at ELSE CURRENT_TIMESTAMP END,completed_at=CASE WHEN daily_closure_steps.status='COMPLETED' THEN daily_closure_steps.completed_at ELSE NULL END,failure_code=CASE WHEN daily_closure_steps.status='COMPLETED' THEN daily_closure_steps.failure_code ELSE NULL END", UUID.randomUUID(),runId,code); }
    @Transactional public void completeStep(UUID runId,String code,String evidence){jdbc.update("UPDATE daily_closure_steps SET status='COMPLETED',completed_at=CURRENT_TIMESTAMP,evidence=? WHERE run_id=? AND step_code=? AND status<>'COMPLETED'",evidence,runId,code);}
    @Transactional public void failStep(UUID runId,String code,String failure,String evidence){jdbc.update("UPDATE daily_closure_steps SET status='FAILED',completed_at=CURRENT_TIMESTAMP,failure_code=?,evidence=? WHERE run_id=? AND step_code=?",failure,evidence,runId,code);}
}
