package es.idynamicsax.ostris.service;

import es.idynamicsax.ostris.core.ProtocolException;
import es.idynamicsax.ostris.core.UuidV7;
import java.math.BigInteger;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * A community's credit floor for one unit, set by the community's governance and kept with its
 * provenance (V9__credit_floor_policy.sql). osTRIS does not decide the number and does not read the
 * governance: the caller presents the reference and the SHA-256 digest of the decision that adopted
 * it, and osTRIS keeps them next to the floor it applied. Setting a policy:
 * <ul>
 *   <li>applies the floor to every INDIVIDUAL account of the unit (special community accounts keep
 *   theirs);</li>
 *   <li>becomes the floor of every later activation in that unit;</li>
 *   <li>is idempotent per decision digest: presenting the same decision again returns the policy it
 *   already set, so a caller may retry safely;</li>
 *   <li>never moves a balance. A floor raised above an account's balance only stops further debits
 *   until the balance recovers; incoming amounts are always accepted (JournalCommitService).</li>
 * </ul>
 */
@Service
public class CreditFloorPolicyService {
    private static final Pattern DIGEST = Pattern.compile("^[0-9a-f]{64}$");
    private final JdbcTemplate jdbc;

    public CreditFloorPolicyService(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @Transactional
    public CreditFloorPolicy set(UUID tenant, UUID community, UUID unit, BigInteger floor, String policyReference,
            String policyDigest, UUID actor) {
        if (floor == null || floor.signum() > 0) throw new ProtocolException("INVALID_CREDIT_FLOOR", "Credit floor must be zero or negative");
        if (policyReference == null || policyReference.isBlank() || policyReference.length() > 200)
            throw new ProtocolException("INVALID_REQUEST", "A policy reference (at most 200 characters) is required");
        if (policyDigest == null || !DIGEST.matcher(policyDigest).matches())
            throw new ProtocolException("INVALID_REQUEST", "The policy digest must be a lowercase SHA-256 hex digest");
        // One writer per community at a time: versions stay gapless and a concurrent commit waits on
        // the account rows this update locks.
        List<UUID> locked = jdbc.queryForList("select id from ostris.community where tenant_id=? and id=? for update", UUID.class, tenant, community);
        if (locked.size() != 1) throw new ProtocolException("UNKNOWN_COMMUNITY", "Community not found");
        Integer units = jdbc.queryForObject("select count(*) from ostris.unit_of_account where tenant_id=? and community_id=? and id=?", Integer.class, tenant, community, unit);
        if (units == null || units != 1) throw new ProtocolException("UNKNOWN_UNIT", "Unit not found in this community");

        List<CreditFloorPolicy> same = jdbc.query(SELECT + " where tenant_id=? and community_id=? and unit_id=? and policy_digest=?",
            (rs, i) -> row(rs), tenant, community, unit, policyDigest);
        if (!same.isEmpty()) {
            CreditFloorPolicy existing = same.getFirst();
            if (new BigInteger(existing.creditFloor()).compareTo(floor) != 0)
                throw new ProtocolException("POLICY_DIGEST_REUSED", "This decision digest already set a different credit floor");
            return existing;
        }
        int updated = jdbc.update("update ostris.account set credit_floor=? where tenant_id=? and community_id=? and unit_id=? and account_type='INDIVIDUAL'",
            floor, tenant, community, unit);
        Integer version = jdbc.queryForObject("select coalesce(max(policy_version),0)+1 from ostris.credit_floor_policy where tenant_id=? and community_id=? and unit_id=?",
            Integer.class, tenant, community, unit);
        UUID id = UuidV7.generate();
        jdbc.update("insert into ostris.credit_floor_policy(id,tenant_id,community_id,unit_id,policy_version,credit_floor,policy_reference,policy_digest,accounts_updated,set_by,set_at)"
            + " values(?,?,?,?,?,?,?,?,?,?,?)", id, tenant, community, unit, version, floor, policyReference.trim(), policyDigest, updated, actor,
            Timestamp.from(Instant.now()));
        return current(tenant, community, unit).orElseThrow();
    }

    /** The policy in force for this unit, if the community ever set one. */
    public Optional<CreditFloorPolicy> current(UUID tenant, UUID community, UUID unit) {
        return jdbc.query(SELECT + " where tenant_id=? and community_id=? and unit_id=? order by policy_version desc limit 1",
            (rs, i) -> row(rs), tenant, community, unit).stream().findFirst();
    }

    /** Every policy this unit had, newest first. */
    public List<CreditFloorPolicy> history(UUID tenant, UUID community, UUID unit) {
        return jdbc.query(SELECT + " where tenant_id=? and community_id=? and unit_id=? order by policy_version desc",
            (rs, i) -> row(rs), tenant, community, unit);
    }

    private static final String SELECT = "select id,community_id,unit_id,policy_version,credit_floor,policy_reference,policy_digest,accounts_updated,set_by,set_at from ostris.credit_floor_policy";

    private static CreditFloorPolicy row(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new CreditFloorPolicy(rs.getObject("id", UUID.class), rs.getObject("community_id", UUID.class), rs.getObject("unit_id", UUID.class),
            rs.getInt("policy_version"), rs.getBigDecimal("credit_floor").toBigIntegerExact().toString(), rs.getString("policy_reference"),
            rs.getString("policy_digest"), rs.getInt("accounts_updated"), rs.getObject("set_by", UUID.class),
            rs.getTimestamp("set_at").toInstant());
    }

    /** Amounts in minor units as decimal strings, like every other osTRIS amount on the wire. */
    public record CreditFloorPolicy(UUID policyId, UUID communityId, UUID unitId, int version, String creditFloor,
        String policyReference, String policyDigest, int accountsUpdated, UUID setBy, Instant setAt) {}
}
