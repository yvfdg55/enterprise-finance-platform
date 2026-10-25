package com.example.platform.compliance.application;

import java.util.UUID;

import com.example.platform.audit.application.AuditEventService;
import com.example.platform.audit.domain.AuditEventDraft;
import com.example.platform.audit.domain.AuditOutcome;
import com.example.platform.compliance.domain.ComplianceException;
import com.example.platform.compliance.domain.ComplianceRecords;
import com.example.platform.compliance.persistence.ComplianceRepository;
import com.example.platform.identity.authentication.IdentityPrincipal;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ComplianceService {
    private final ComplianceRepository repository;
    private final AuditEventService audit;
    public ComplianceService(ComplianceRepository repository, AuditEventService audit) { this.repository=repository; this.audit=audit; }

    @Transactional public ComplianceRecords.RiskAssessment proposeRisk(UUID profile,String level,String reason){UUID actor=require("compliance:risk:propose"); var result=repository.proposeRisk(profile,level,reason,actor); repository.audit(profile,"RISK_ASSESSMENT",result.assessmentId(),"RISK_PROPOSED",actor); audit.record(AuditEventDraft.user(actor,"COMPLIANCE.RISK_PROPOSED","COMPLIANCE",result.assessmentId(),"RISK_ASSESSMENT",result.assessmentId(),profile,null,"PROPOSED",AuditOutcome.SUCCESS,reason,"RISK_PROPOSED")); return result;}
    @Transactional public ComplianceRecords.RiskAssessment decideRisk(UUID id,String decision){if(!"APPROVE".equals(decision)&&!"DECLINE".equals(decision))throw new ComplianceException("DECISION_CODE_INVALID","Risk decision must be APPROVE or DECLINE");UUID actor=require("compliance:risk:approve");var found=repository.findRisk(id).orElseThrow(()->new ComplianceException("RISK_NOT_FOUND","Risk assessment not found"));if(found.proposedByUserId().equals(actor))throw new AccessDeniedException("Independent approval is required");String status="APPROVE".equals(decision)?"APPROVED":"DECLINED";repository.decideRisk(id,status,decision,actor);repository.audit(found.customerProfileId(),"RISK_ASSESSMENT",id,decision,actor);audit.record(AuditEventDraft.user(actor,"COMPLIANCE.RISK_DECIDED","COMPLIANCE",id,"RISK_ASSESSMENT",id,found.customerProfileId(),"PROPOSED",status,AuditOutcome.SUCCESS,decision,decision));return repository.findRisk(id).orElseThrow();}
    @Transactional public ComplianceRecords.ReviewCase openReview(UUID profile,String type,String reason){UUID actor=require("compliance:review:manage");var result=repository.openReview(profile,type,reason,actor);repository.audit(profile,"REVIEW_CASE",result.reviewCaseId(),"REVIEW_OPENED",actor);audit.record(AuditEventDraft.user(actor,"COMPLIANCE.REVIEW_OPENED","COMPLIANCE",result.reviewCaseId(),"REVIEW_CASE",result.reviewCaseId(),profile,null,"OPEN",AuditOutcome.SUCCESS,reason,"REVIEW_OPENED"));return result;}
    @Transactional public ComplianceRecords.ReviewCase decideReview(UUID id,String decision){if(!"RESOLVE".equals(decision)&&!"REJECT".equals(decision))throw new ComplianceException("DECISION_CODE_INVALID","Review decision must be RESOLVE or REJECT");UUID actor=require("compliance:review:manage");var found=repository.findReview(id).orElseThrow(()->new ComplianceException("REVIEW_NOT_FOUND","Review case not found"));String status="RESOLVE".equals(decision)?"RESOLVED":"REJECTED";repository.decideReview(id,status,decision,actor);repository.audit(found.customerProfileId(),"REVIEW_CASE",id,decision,actor);audit.record(AuditEventDraft.user(actor,"COMPLIANCE.REVIEW_DECIDED","COMPLIANCE",id,"REVIEW_CASE",id,found.customerProfileId(),found.status(),status,AuditOutcome.SUCCESS,decision,decision));return repository.findReview(id).orElseThrow();}
    @Transactional public ComplianceRecords.Restriction placeRestriction(UUID profile,String type,String reason,UUID source){UUID actor=require("compliance:restriction:manage");var review=repository.findReview(source).orElseThrow(()->new ComplianceException("REVIEW_NOT_FOUND","Source review case not found"));if(!review.customerProfileId().equals(profile))throw new ComplianceException("PROFILE_MISMATCH","Restriction profile differs from review profile");var result=repository.placeRestriction(profile,type,reason,source,actor);repository.audit(profile,"RESTRICTION",result.restrictionId(),"RESTRICTION_PLACED",actor);audit.record(AuditEventDraft.user(actor,"COMPLIANCE.RESTRICTION_PLACED","COMPLIANCE",result.restrictionId(),"RESTRICTION",result.restrictionId(),profile,null,"ACTIVE",AuditOutcome.SUCCESS,reason,"RESTRICTION_PLACED"));return result;}
    @Transactional public ComplianceRecords.Restriction releaseRestriction(UUID id,String reason){UUID actor=require("compliance:restriction:manage");var found=repository.findRestriction(id).orElseThrow(()->new ComplianceException("RESTRICTION_NOT_FOUND","Restriction not found"));repository.releaseRestriction(id,reason,actor);repository.audit(found.customerProfileId(),"RESTRICTION",id,"RESTRICTION_RELEASED",actor);audit.record(AuditEventDraft.user(actor,"COMPLIANCE.RESTRICTION_RELEASED","COMPLIANCE",id,"RESTRICTION",id,found.customerProfileId(),"ACTIVE","RELEASED",AuditOutcome.SUCCESS,reason,"RESTRICTION_RELEASED"));return repository.findRestriction(id).orElseThrow();}
    @Transactional(readOnly=true) public ComplianceRecords.RiskAssessment risk(UUID id){require("compliance:read");return repository.findRisk(id).orElseThrow();}
    @Transactional(readOnly=true) public ComplianceRecords.ReviewCase review(UUID id){require("compliance:read");return repository.findReview(id).orElseThrow();}
    @Transactional(readOnly=true) public ComplianceRecords.Restriction restriction(UUID id){require("compliance:read");return repository.findRestriction(id).orElseThrow();}
    private UUID require(String authority){Authentication a=SecurityContextHolder.getContext().getAuthentication();if(a==null||!(a.getPrincipal() instanceof IdentityPrincipal p)||a.getAuthorities().stream().noneMatch(x->authority.equals(x.getAuthority())))throw new AccessDeniedException("Required compliance authority is missing");return p.getUserId();}
}
