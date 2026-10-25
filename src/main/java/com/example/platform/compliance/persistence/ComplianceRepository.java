package com.example.platform.compliance.persistence;

import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.compliance.domain.ComplianceRecords;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class ComplianceRepository {
    private final JdbcTemplate jdbc;
    public ComplianceRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional public ComplianceRecords.RiskAssessment proposeRisk(UUID profile, String level, String reason, UUID actor) {
        UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO compliance_risk_assessments(assessment_id,customer_profile_id,risk_level,status,reason_code,proposed_by_user_id) VALUES(?,?,?,'PROPOSED',?,?)",id,profile,level,reason,actor); return risk(id);
    }
    @Transactional public void decideRisk(UUID id, String status, String decision, UUID actor) { if ("APPROVED".equals(status)) jdbc.update("UPDATE compliance_risk_assessments SET status='SUPERSEDED',decision_code='SUPERSEDED',approved_by_user_id=?,decided_at=CURRENT_TIMESTAMP WHERE customer_profile_id=(SELECT customer_profile_id FROM compliance_risk_assessments WHERE assessment_id=?) AND status='APPROVED'",actor,id); jdbc.update("UPDATE compliance_risk_assessments SET status=?,decision_code=?,approved_by_user_id=?,decided_at=CURRENT_TIMESTAMP WHERE assessment_id=? AND status='PROPOSED'",status,decision,actor,id); }
    public Optional<ComplianceRecords.RiskAssessment> findRisk(UUID id) { return jdbc.query("SELECT * FROM compliance_risk_assessments WHERE assessment_id=?",riskMapper(),id).stream().findFirst(); }
    private ComplianceRecords.RiskAssessment risk(UUID id) { return findRisk(id).orElseThrow(); }
    @Transactional public ComplianceRecords.ReviewCase openReview(UUID profile,String type,String reason,UUID actor) { UUID id=UUID.randomUUID(); jdbc.update("INSERT INTO compliance_review_cases(review_case_id,customer_profile_id,case_type,status,reason_code,opened_by_user_id) VALUES(?,?,?,'OPEN',?,?)",id,profile,type,reason,actor); return findReview(id).orElseThrow(); }
    @Transactional public void decideReview(UUID id,String status,String decision,UUID actor){jdbc.update("UPDATE compliance_review_cases SET status=?,decision_code=?,decided_by_user_id=?,decided_at=CURRENT_TIMESTAMP WHERE review_case_id=? AND status IN ('OPEN','UNDER_REVIEW')",status,decision,actor,id);}
    public Optional<ComplianceRecords.ReviewCase> findReview(UUID id){return jdbc.query("SELECT * FROM compliance_review_cases WHERE review_case_id=?",reviewMapper(),id).stream().findFirst();}
    @Transactional public ComplianceRecords.Restriction placeRestriction(UUID profile,String type,String reason,UUID source,UUID actor){UUID id=UUID.randomUUID();jdbc.update("INSERT INTO compliance_restrictions(restriction_id,customer_profile_id,restriction_type,status,reason_code,source_review_case_id,placed_by_user_id) VALUES(?,?,?,'ACTIVE',?,?,?)",id,profile,type,reason,source,actor);return findRestriction(id).orElseThrow();}
    @Transactional public void releaseRestriction(UUID id,String reason,UUID actor){jdbc.update("UPDATE compliance_restrictions SET status='RELEASED',released_by_user_id=?,released_at=CURRENT_TIMESTAMP,release_reason_code=? WHERE restriction_id=? AND status='ACTIVE'",actor,reason,id);}
    public Optional<ComplianceRecords.Restriction> findRestriction(UUID id){return jdbc.query("SELECT * FROM compliance_restrictions WHERE restriction_id=?",restrictionMapper(),id).stream().findFirst();}
    public boolean hasActiveRestriction(UUID profile,String type){Integer n=jdbc.queryForObject("SELECT COUNT(*) FROM compliance_restrictions WHERE customer_profile_id=? AND status='ACTIVE' AND (restriction_type=? OR restriction_type='FULL_SERVICE')",Integer.class,profile,type);return n!=null&&n>0;}
    @Transactional public void audit(UUID profile,String type,UUID object,String decision,UUID actor){jdbc.update("INSERT INTO compliance_decision_audit(decision_id,customer_profile_id,object_type,object_id,decision_code,actor_user_id) VALUES(?,?,?,?,?,?)",UUID.randomUUID(),profile,type,object,decision,actor);}
    private org.springframework.jdbc.core.RowMapper<ComplianceRecords.RiskAssessment> riskMapper(){return (r,n)->new ComplianceRecords.RiskAssessment(r.getObject("assessment_id",UUID.class),r.getObject("customer_profile_id",UUID.class),r.getString("risk_level"),r.getString("status"),r.getString("reason_code"),r.getString("decision_code"),r.getObject("proposed_by_user_id",UUID.class),r.getObject("approved_by_user_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("decided_at")==null?null:r.getTimestamp("decided_at").toInstant());}
    private org.springframework.jdbc.core.RowMapper<ComplianceRecords.ReviewCase> reviewMapper(){return (r,n)->new ComplianceRecords.ReviewCase(r.getObject("review_case_id",UUID.class),r.getObject("customer_profile_id",UUID.class),r.getString("case_type"),r.getString("status"),r.getString("reason_code"),r.getString("decision_code"),r.getObject("opened_by_user_id",UUID.class),r.getObject("decided_by_user_id",UUID.class),r.getTimestamp("created_at").toInstant(),r.getTimestamp("decided_at")==null?null:r.getTimestamp("decided_at").toInstant());}
    private org.springframework.jdbc.core.RowMapper<ComplianceRecords.Restriction> restrictionMapper(){return (r,n)->new ComplianceRecords.Restriction(r.getObject("restriction_id",UUID.class),r.getObject("customer_profile_id",UUID.class),r.getString("restriction_type"),r.getString("status"),r.getString("reason_code"),r.getObject("source_review_case_id",UUID.class),r.getObject("placed_by_user_id",UUID.class),r.getObject("released_by_user_id",UUID.class),r.getTimestamp("placed_at").toInstant(),r.getTimestamp("released_at")==null?null:r.getTimestamp("released_at").toInstant(),r.getString("release_reason_code"));}
}
