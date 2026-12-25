package ru.posts.persistence.jdbc;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;

/** Workspace memory of ORD marking fields keyed by INN. */
public class OrdInnMemoryJdbc {

    public record InnMemory(
            UUID workspaceId,
            String inn,
            String advertiserName,
            String orgType,
            List<String> kktuCodes,
            Instant updatedAt) {}

    private final NamedParameterJdbcTemplate jdbc;
    private final JdbcTemplate jdbcTemplate;

    public OrdInnMemoryJdbc(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
        this.jdbc = new NamedParameterJdbcTemplate(jdbcTemplate);
    }

    public Optional<InnMemory> find(UUID workspaceId, String inn) {
        if (workspaceId == null || inn == null || inn.isBlank()) {
            return Optional.empty();
        }
        List<InnMemory> rows = jdbc.query(
                """
                SELECT workspace_id, inn, advertiser_name, org_type, kktu_codes, updated_at
                FROM ord_inn_memory
                WHERE workspace_id = :workspaceId AND inn = :inn
                """,
                new MapSqlParameterSource().addValue("workspaceId", workspaceId).addValue("inn", inn),
                this::map);
        return rows.stream().findFirst();
    }

    public List<InnMemory> list(UUID workspaceId) {
        if (workspaceId == null) {
            return List.of();
        }
        return jdbc.query(
                """
                SELECT workspace_id, inn, advertiser_name, org_type, kktu_codes, updated_at
                FROM ord_inn_memory
                WHERE workspace_id = :workspaceId
                ORDER BY updated_at DESC
                """,
                new MapSqlParameterSource().addValue("workspaceId", workspaceId),
                this::map);
    }

    public void upsert(UUID workspaceId, String inn, String advertiserName, String orgType, List<String> kktuCodes) {
        jdbc.update(
                """
                INSERT INTO ord_inn_memory (workspace_id, inn, advertiser_name, org_type, kktu_codes, updated_at)
                VALUES (:workspaceId, :inn, :advertiserName, :orgType, :kktuCodes, now())
                ON CONFLICT (workspace_id, inn) DO UPDATE
                SET advertiser_name = EXCLUDED.advertiser_name,
                    org_type = EXCLUDED.org_type,
                    kktu_codes = EXCLUDED.kktu_codes,
                    updated_at = now()
                """,
                new MapSqlParameterSource()
                        .addValue("workspaceId", workspaceId)
                        .addValue("inn", inn)
                        .addValue("advertiserName", advertiserName)
                        .addValue("orgType", orgType)
                        .addValue("kktuCodes", toTextArray(kktuCodes)));
    }

    private Array toTextArray(List<String> values) {
        String[] arr = values == null ? new String[0] : values.toArray(String[]::new);
        return jdbcTemplate.execute((java.sql.Connection conn) -> conn.createArrayOf("text", arr));
    }

    private InnMemory map(java.sql.ResultSet rs, int rowNum) throws java.sql.SQLException {
        Array array = rs.getArray("kktu_codes");
        String[] codes = array == null ? new String[0] : (String[]) array.getArray();
        Timestamp updated = rs.getTimestamp("updated_at");
        return new InnMemory(
                rs.getObject("workspace_id", UUID.class),
                rs.getString("inn"),
                rs.getString("advertiser_name"),
                rs.getString("org_type"),
                codes == null ? List.of() : List.of(codes),
                updated == null ? null : updated.toInstant());
    }
}
