package com.example.platform.branch.persistence;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.example.platform.branch.domain.BankBranchRecord;
import com.example.platform.branch.domain.BankBranchStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

@Repository
public class BankBranchRepository {
    private final JdbcTemplate jdbc;

    public BankBranchRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(BankBranchRecord branch) {
        jdbc.update("""
                INSERT INTO bank_branches(branch_id, branch_code, name_en, name_ar, region_en, region_ar,
                    status, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, branch.branchId(), branch.branchCode(), branch.nameEn(), branch.nameAr(),
                branch.regionEn(), branch.regionAr(), branch.status().name(), branch.createdByUserId(),
                timestamp(branch.createdAt()), timestamp(branch.updatedAt()));
    }

    public Optional<BankBranchRecord> find(UUID branchId, boolean lock) {
        String sql = """
                SELECT branch_id, branch_code, name_en, name_ar, region_en, region_ar, status,
                       created_by_user_id, created_at, updated_at
                FROM bank_branches WHERE branch_id = ?
                """ + (lock ? " FOR UPDATE" : "");
        return jdbc.query(sql, mapper(), branchId).stream().findFirst();
    }

    public Optional<BankBranchRecord> findByCode(String branchCode) {
        return jdbc.query("""
                SELECT branch_id, branch_code, name_en, name_ar, region_en, region_ar, status,
                       created_by_user_id, created_at, updated_at
                FROM bank_branches WHERE branch_code = ?
                """, mapper(), branchCode).stream().findFirst();
    }

    public List<BankBranchRecord> findByStatus(BankBranchStatus status) {
        if (status == null) {
            return jdbc.query("""
                    SELECT branch_id, branch_code, name_en, name_ar, region_en, region_ar, status,
                           created_by_user_id, created_at, updated_at
                    FROM bank_branches ORDER BY branch_code
                    """, mapper());
        }
        return jdbc.query("""
                SELECT branch_id, branch_code, name_en, name_ar, region_en, region_ar, status,
                       created_by_user_id, created_at, updated_at
                FROM bank_branches WHERE status = ? ORDER BY branch_code
                """, mapper(), status.name());
    }

    public int updateDetails(UUID branchId, String nameEn, String nameAr, String regionEn,
            String regionAr, Instant updatedAt) {
        return jdbc.update("""
                UPDATE bank_branches
                SET name_en = ?, name_ar = ?, region_en = ?, region_ar = ?, updated_at = ?
                WHERE branch_id = ? AND status = 'DRAFT'
                """, nameEn, nameAr, regionEn, regionAr, timestamp(updatedAt), branchId);
    }

    public int transition(UUID branchId, BankBranchStatus from, BankBranchStatus to, Instant updatedAt) {
        return jdbc.update("""
                UPDATE bank_branches SET status = ?, updated_at = ?
                WHERE branch_id = ? AND status = ?
                """, to.name(), timestamp(updatedAt), branchId, from.name());
    }

    private static org.springframework.jdbc.core.RowMapper<BankBranchRecord> mapper() {
        return (rs, rowNum) -> new BankBranchRecord(
                rs.getObject("branch_id", UUID.class), rs.getString("branch_code"),
                rs.getString("name_en"), rs.getString("name_ar"), rs.getString("region_en"),
                rs.getString("region_ar"), BankBranchStatus.valueOf(rs.getString("status")),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static Timestamp timestamp(Instant value) {
        return Timestamp.from(value);
    }
}
