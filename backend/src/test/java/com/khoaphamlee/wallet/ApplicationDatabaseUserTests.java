package com.khoaphamlee.wallet;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.khoaphamlee.wallet.PostgresConfiguration.DatabaseOwner;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;

/** ADR 0009: what somebody could do in the database with the connection of the application. */
@SpringBootTest
@Import(TestcontainersConfiguration.class)
class ApplicationDatabaseUserTests {

    /** The connection of the application. */
    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private DatabaseOwner databaseOwner;

    @ParameterizedTest
    @ValueSource(
            strings = {
                "UPDATE ledger_entries SET amount = 1",
                "DELETE FROM ledger_entries",
                "TRUNCATE ledger_entries",
                "UPDATE audit_logs SET ip = NULL",
                "DELETE FROM audit_logs",
                "TRUNCATE audit_logs",
                "DELETE FROM transactions",
                "SELECT * FROM flyway_schema_history"
            })
    void historyCannotBeChanged(String sql) {
        assertThatThrownBy(() -> jdbcTemplate.execute(sql)).hasMessageContaining("permission denied");
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "ALTER TABLE audit_logs DISABLE TRIGGER audit_logs_insert_only",
                "DROP TABLE audit_logs",
                "ALTER FUNCTION audit_logs_expire_before() RENAME TO other"
            })
    void protectionCannotBeSwitchedOff(String sql) {
        assertThatThrownBy(() -> jdbcTemplate.execute(sql)).hasMessageContaining("must be owner");
    }

    @Test
    void triggersCannotBeSkippedForTheConnection() {
        assertThatThrownBy(() -> jdbcTemplate.execute("SET session_replication_role = replica"))
                .hasMessageContaining("permission denied");
    }

    /** A new table must be added here on purpose, together with the GRANT in its migration. */
    @Test
    void onlyTheseTablesCanBeUpdatedAndNoneDeleted() {
        assertThat(tablesWith("UPDATE"))
                .containsExactly(
                        "outbox_events", "payment_orders", "refresh_tokens", "transactions", "users", "wallets");
        assertThat(tablesWith("DELETE")).isEmpty();
        assertThat(tablesWith("TRUNCATE")).isEmpty();
    }

    private List<String> tablesWith(String privilege) {
        return databaseOwner.jdbc().queryForList("""
                        SELECT relname FROM pg_class
                        WHERE relnamespace = 'public'::regnamespace AND relkind = 'r'
                          AND has_table_privilege('wallet_app', oid, ?)
                        ORDER BY relname
                        """, String.class, privilege);
    }
}
