package com.example.platform.accounts.product.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

@Repository
public class AccountProductRepository {

    private final JdbcTemplate jdbc;

    public AccountProductRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Transactional
    public void insert(AccountProductRecord product) {
        jdbc.update("""
                INSERT INTO account_products(
                    product_id, product_code, product_type, name_en, name_ar,
                    description_en, description_ar, minimum_balance, maximum_balance,
                    status, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, product.productId(), product.productCode(), product.productType().name(),
                product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(),
                product.minimumBalance(), product.maximumBalance(), product.status().name(),
                product.createdByUserId(), timestamp(product.createdAt()), timestamp(product.updatedAt()));

        if (product.supportedCurrencies() != null && !product.supportedCurrencies().isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO account_product_currencies(product_id, currency_code)
                    VALUES (?, ?)
                    """, product.supportedCurrencies().stream()
                    .map(currency -> new Object[] { product.productId(), currency })
                    .toList());
        }
    }

    public Optional<AccountProductRecord> find(UUID productId, boolean lock) {
        String sql = """
                SELECT p.product_id, p.product_code, p.product_type, p.name_en, p.name_ar,
                       p.description_en, p.description_ar, p.minimum_balance, p.maximum_balance,
                       p.status, p.created_by_user_id, p.created_at, p.updated_at,
                       c.currency_code
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                WHERE p.product_id = ?
                """ + (lock ? " FOR UPDATE OF p" : "");
        List<AccountProductRecord> products = jdbc.query(sql, productRowMapper(), productId);
        return aggregate(products).stream().findFirst();
    }

    public Optional<AccountProductRecord> findByCode(String productCode) {
        List<AccountProductRecord> products = jdbc.query("""
                SELECT p.product_id, p.product_code, p.product_type, p.name_en, p.name_ar,
                       p.description_en, p.description_ar, p.minimum_balance, p.maximum_balance,
                       p.status, p.created_by_user_id, p.created_at, p.updated_at,
                       c.currency_code
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                WHERE p.product_code = ?
                """, productRowMapper(), productCode);
        return aggregate(products).stream().findFirst();
    }

    public List<AccountProductRecord> findByStatus(AccountProductStatus status) {
        List<AccountProductRecord> products = jdbc.query("""
                SELECT p.product_id, p.product_code, p.product_type, p.name_en, p.name_ar,
                       p.description_en, p.description_ar, p.minimum_balance, p.maximum_balance,
                       p.status, p.created_by_user_id, p.created_at, p.updated_at,
                       c.currency_code
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                WHERE p.status = ?
                ORDER BY p.product_code
                """, productRowMapper(), status.name());
        return aggregate(products);
    }

    public int activate(UUID productId, Instant updatedAt) {
        return jdbc.update("""
                UPDATE account_products
                SET status = 'ACTIVE', updated_at = ?
                WHERE product_id = ? AND status = 'DRAFT'
                """, timestamp(updatedAt), productId);
    }

    public int suspend(UUID productId, Instant updatedAt) {
        return jdbc.update("""
                UPDATE account_products
                SET status = 'SUSPENDED', updated_at = ?
                WHERE product_id = ? AND status = 'ACTIVE'
                """, timestamp(updatedAt), productId);
    }

    private static List<AccountProductRecord> aggregate(List<AccountProductRecord> rows) {
        List<AccountProductRecord> result = new ArrayList<>();
        for (AccountProductRecord row : rows) {
            if (result.isEmpty() || !result.get(result.size() - 1).productId().equals(row.productId())) {
                result.add(row);
            } else {
                AccountProductRecord previous = result.remove(result.size() - 1);
                Set<String> currencies = new LinkedHashSet<>(previous.supportedCurrencies());
                currencies.addAll(row.supportedCurrencies());
                result.add(withCurrencies(previous, currencies));
            }
        }
        return result;
    }

    private static AccountProductRecord withCurrencies(AccountProductRecord product, Set<String> currencies) {
        return new AccountProductRecord(product.productId(), product.productCode(), product.productType(),
                product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(), currencies,
                product.minimumBalance(), product.maximumBalance(), product.status(), product.createdByUserId(),
                product.createdAt(), product.updatedAt());
    }

    private static RowMapper<AccountProductRecord> productRowMapper() {
        return (rs, rowNum) -> new AccountProductRecord(
                rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                AccountProductType.valueOf(rs.getString("product_type")), rs.getString("name_en"),
                rs.getString("name_ar"), rs.getString("description_en"), rs.getString("description_ar"),
                rs.getString("currency_code") == null ? Set.of() : Set.of(rs.getString("currency_code")),
                rs.getBigDecimal("minimum_balance"), rs.getBigDecimal("maximum_balance"),
                AccountProductStatus.valueOf(rs.getString("status")),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.from(instant);
    }
}
