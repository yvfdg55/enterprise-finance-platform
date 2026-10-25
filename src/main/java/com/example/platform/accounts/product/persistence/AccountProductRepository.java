package com.example.platform.accounts.product.persistence;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Timestamp;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;

import com.example.platform.accounts.product.domain.AccountProductRecord;
import com.example.platform.accounts.product.domain.AccountProductChannelLimitRecord;
import com.example.platform.accounts.product.domain.AccountProductStatus;
import com.example.platform.accounts.product.domain.AccountProductType;
import com.example.platform.customer.domain.CustomerType;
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
                    daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                    monthly_credit_limit, monthly_debit_limit, monthly_transaction_count_limit,
                    status, created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, product.productId(), product.productCode(), product.productType().name(),
                product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(),
                product.minimumBalance(), product.maximumBalance(), product.dailyCreditLimit(), product.dailyDebitLimit(),
                product.dailyTransactionCountLimit(), product.monthlyCreditLimit(), product.monthlyDebitLimit(),
                product.monthlyTransactionCountLimit(), product.status().name(),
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
                       p.daily_credit_limit, p.daily_debit_limit, p.daily_transaction_count_limit,
                       p.monthly_credit_limit, p.monthly_debit_limit, p.monthly_transaction_count_limit,
                       c.currency_code, e.customer_type
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                LEFT JOIN account_product_customer_types e ON e.product_id = p.product_id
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
                       p.daily_credit_limit, p.daily_debit_limit, p.daily_transaction_count_limit,
                       p.monthly_credit_limit, p.monthly_debit_limit, p.monthly_transaction_count_limit,
                       c.currency_code, e.customer_type
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                LEFT JOIN account_product_customer_types e ON e.product_id = p.product_id
                WHERE p.product_code = ?
                """, productRowMapper(), productCode);
        return aggregate(products).stream().findFirst();
    }

    public List<AccountProductRecord> findByStatus(AccountProductStatus status) {
        List<AccountProductRecord> products = jdbc.query("""
                SELECT p.product_id, p.product_code, p.product_type, p.name_en, p.name_ar,
                       p.description_en, p.description_ar, p.minimum_balance, p.maximum_balance,
                       p.status, p.created_by_user_id, p.created_at, p.updated_at,
                       p.daily_credit_limit, p.daily_debit_limit, p.daily_transaction_count_limit,
                       p.monthly_credit_limit, p.monthly_debit_limit, p.monthly_transaction_count_limit,
                       c.currency_code, e.customer_type
                FROM account_products p
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                LEFT JOIN account_product_customer_types e ON e.product_id = p.product_id
                WHERE p.status = ?
                ORDER BY p.product_code
                """, productRowMapper(), status.name());
        return aggregate(products);
    }

    public List<AccountProductRecord> findPage(AccountProductStatus status, int limit, int offset) {
        String sql = """
                WITH page_products AS (
                    SELECT product_id
                    FROM account_products
                    """ + (status == null ? "" : " WHERE status = ? ") + """
                    ORDER BY product_code
                    LIMIT ? OFFSET ?
                )
                SELECT p.product_id, p.product_code, p.product_type, p.name_en, p.name_ar,
                       p.description_en, p.description_ar, p.minimum_balance, p.maximum_balance,
                       p.status, p.created_by_user_id, p.created_at, p.updated_at,
                       p.daily_credit_limit, p.daily_debit_limit, p.daily_transaction_count_limit,
                       p.monthly_credit_limit, p.monthly_debit_limit, p.monthly_transaction_count_limit,
                       c.currency_code, e.customer_type
                FROM account_products p
                JOIN page_products page ON page.product_id = p.product_id
                LEFT JOIN account_product_currencies c ON c.product_id = p.product_id
                LEFT JOIN account_product_customer_types e ON e.product_id = p.product_id
                ORDER BY p.product_code, c.currency_code""";
        List<Object> arguments = new ArrayList<>();
        if (status != null) {
            arguments.add(status.name());
        }
        arguments.add(limit);
        arguments.add(offset);
        return aggregate(jdbc.query(sql, productRowMapper(), arguments.toArray()));
    }

    public long count(AccountProductStatus status) {
        if (status == null) {
            return jdbc.queryForObject("SELECT COUNT(*) FROM account_products", Long.class);
        }
        return jdbc.queryForObject("SELECT COUNT(*) FROM account_products WHERE status = ?", Long.class,
                status.name());
    }

    @Transactional
    public int addCurrency(UUID productId, String currencyCode) {
        return jdbc.update("""
                INSERT INTO account_product_currencies(product_id, currency_code)
                VALUES (?, ?)
                """, productId, currencyCode);
    }

    @Transactional
    public void replaceEligibleCustomerTypes(UUID productId, Set<CustomerType> customerTypes) {
        jdbc.update("DELETE FROM account_product_customer_types WHERE product_id = ?", productId);
        if (customerTypes != null && !customerTypes.isEmpty()) {
            jdbc.batchUpdate("""
                    INSERT INTO account_product_customer_types(product_id, customer_type)
                    VALUES (?, ?)
                    """, customerTypes.stream()
                    .map(type -> new Object[] { productId, type.name() })
                    .toList());
        }
    }

    @Transactional
    public int updateDetails(UUID productId, String nameEn, String nameAr,
            String descriptionEn, String descriptionAr, Instant updatedAt) {
        return jdbc.update("""
                UPDATE account_products
                SET name_en = ?, name_ar = ?, description_en = ?, description_ar = ?, updated_at = ?
                WHERE product_id = ? AND status = 'DRAFT'
                """, nameEn, nameAr, descriptionEn, descriptionAr, timestamp(updatedAt), productId);
    }

    @Transactional
    public int updateDailyLimits(UUID productId, BigDecimal dailyCreditLimit, BigDecimal dailyDebitLimit,
            Integer dailyTransactionCountLimit, Instant updatedAt) {
        return jdbc.update("""
                UPDATE account_products
                SET daily_credit_limit = ?, daily_debit_limit = ?, daily_transaction_count_limit = ?, updated_at = ?
                WHERE product_id = ? AND status = 'DRAFT'
                """, dailyCreditLimit, dailyDebitLimit, dailyTransactionCountLimit, timestamp(updatedAt), productId);
    }

    @Transactional
    public int updateMonthlyLimits(UUID productId, BigDecimal monthlyCreditLimit, BigDecimal monthlyDebitLimit,
            Integer monthlyTransactionCountLimit, Instant updatedAt) {
        return jdbc.update("""
                UPDATE account_products
                SET monthly_credit_limit = ?, monthly_debit_limit = ?, monthly_transaction_count_limit = ?, updated_at = ?
                WHERE product_id = ? AND status = 'DRAFT'
                """, monthlyCreditLimit, monthlyDebitLimit, monthlyTransactionCountLimit, timestamp(updatedAt), productId);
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

    public void insertChannelLimit(AccountProductChannelLimitRecord limit) {
        jdbc.update("""
                INSERT INTO account_product_channel_branch_limits(
                    limit_id, product_id, channel_code, branch_id, operation_type,
                    daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                    created_by_user_id, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                """, limit.limitId(), limit.productId(), limit.channelCode(), limit.branchId(), limit.operationType(),
                limit.dailyCreditLimit(), limit.dailyDebitLimit(), limit.dailyTransactionCountLimit(),
                limit.createdByUserId(), timestamp(limit.createdAt()), timestamp(limit.updatedAt()));
    }

    public List<AccountProductChannelLimitRecord> findChannelLimits(UUID productId) {
        return jdbc.query("""
                SELECT limit_id, product_id, channel_code, branch_id, operation_type,
                       daily_credit_limit, daily_debit_limit, daily_transaction_count_limit,
                       created_by_user_id, created_at, updated_at
                FROM account_product_channel_branch_limits
                WHERE product_id = ? ORDER BY channel_code, branch_id NULLS LAST, operation_type
                """, (rs, row) -> mapChannelLimit(rs), productId);
    }

    private static AccountProductChannelLimitRecord mapChannelLimit(ResultSet rs) throws SQLException {
        return new AccountProductChannelLimitRecord(rs.getObject("limit_id", UUID.class),
                rs.getObject("product_id", UUID.class), rs.getString("channel_code"),
                rs.getObject("branch_id", UUID.class), rs.getString("operation_type"),
                rs.getBigDecimal("daily_credit_limit"), rs.getBigDecimal("daily_debit_limit"),
                rs.getObject("daily_transaction_count_limit", Integer.class),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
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
                Set<CustomerType> customerTypes = new LinkedHashSet<>(previous.eligibleCustomerTypes());
                customerTypes.addAll(row.eligibleCustomerTypes());
                result.add(withAttributes(previous, currencies, customerTypes));
            }
        }
        return result;
    }

    private static AccountProductRecord withAttributes(AccountProductRecord product, Set<String> currencies,
            Set<CustomerType> customerTypes) {
        return new AccountProductRecord(product.productId(), product.productCode(), product.productType(),
                product.nameEn(), product.nameAr(), product.descriptionEn(), product.descriptionAr(), currencies,
                customerTypes,
                product.minimumBalance(), product.maximumBalance(), product.dailyCreditLimit(), product.dailyDebitLimit(),
                product.dailyTransactionCountLimit(), product.monthlyCreditLimit(), product.monthlyDebitLimit(),
                product.monthlyTransactionCountLimit(), product.status(), product.createdByUserId(),
                product.createdAt(), product.updatedAt());
    }

    private static RowMapper<AccountProductRecord> productRowMapper() {
        return (rs, rowNum) -> new AccountProductRecord(
                rs.getObject("product_id", UUID.class), rs.getString("product_code"),
                AccountProductType.valueOf(rs.getString("product_type")), rs.getString("name_en"),
                rs.getString("name_ar"), rs.getString("description_en"), rs.getString("description_ar"),
                rs.getString("currency_code") == null ? Set.of() : Set.of(rs.getString("currency_code")),
                rs.getString("customer_type") == null ? Set.of() : Set.of(CustomerType.valueOf(rs.getString("customer_type"))),
                rs.getBigDecimal("minimum_balance"), rs.getBigDecimal("maximum_balance"),
                rs.getBigDecimal("daily_credit_limit"), rs.getBigDecimal("daily_debit_limit"),
                rs.getObject("daily_transaction_count_limit", Integer.class),
                rs.getBigDecimal("monthly_credit_limit"), rs.getBigDecimal("monthly_debit_limit"),
                rs.getObject("monthly_transaction_count_limit", Integer.class),
                AccountProductStatus.valueOf(rs.getString("status")),
                rs.getObject("created_by_user_id", UUID.class), rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }

    private static Timestamp timestamp(Instant instant) {
        return Timestamp.from(instant);
    }
}
