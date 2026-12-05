package es.idynamicsax.ostris.service;

import es.idynamicsax.ostris.core.ProtocolException;
import es.idynamicsax.ostris.core.UuidV7;
import es.idynamicsax.ostris.persistence.AccountEntity;
import es.idynamicsax.ostris.persistence.AccountRepository;
import es.idynamicsax.ostris.persistence.CommunityRepository;
import es.idynamicsax.ostris.persistence.CreditFloorPolicyEntity;
import es.idynamicsax.ostris.persistence.CreditFloorPolicyRepository;
import java.math.BigInteger;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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
 *   theirs), through the account entities so their optimistic version moves too;</li>
 *   <li>becomes the floor of every later activation in that unit;</li>
 *   <li>is idempotent per decision digest: presenting the same decision again returns the policy it
 *   already set, so a caller may retry safely;</li>
 *   <li>never moves a balance. A floor raised above an account's balance only stops further debits
 *   until the balance recovers; incoming amounts are always accepted (JournalCommitService).</li>
 * </ul>
 * Locks the community, then its accounts in id order: the same order a commit takes them.
 */
@Service
public class CreditFloorPolicyService {
    private static final Pattern DIGEST = Pattern.compile("^[0-9a-f]{64}$");
    private final CommunityRepository communities;
    private final AccountRepository accounts;
    private final CreditFloorPolicyRepository policies;
    private final JdbcTemplate jdbc;

    public CreditFloorPolicyService(CommunityRepository communities, AccountRepository accounts, CreditFloorPolicyRepository policies, JdbcTemplate jdbc) {
        this.communities = communities; this.accounts = accounts; this.policies = policies; this.jdbc = jdbc;
    }

    @Transactional
    public CreditFloorPolicy set(UUID tenant, UUID community, UUID unit, BigInteger floor, String policyReference,
            String policyDigest, UUID actor) {
        if (floor == null || floor.signum() > 0) throw new ProtocolException("INVALID_CREDIT_FLOOR", "Credit floor must be zero or negative");
        if (policyReference == null || policyReference.isBlank() || policyReference.length() > 200)
            throw new ProtocolException("INVALID_REQUEST", "A policy reference (at most 200 characters) is required");
        if (policyDigest == null || !DIGEST.matcher(policyDigest).matches())
            throw new ProtocolException("INVALID_REQUEST", "The policy digest must be a lowercase SHA-256 hex digest");
        communities.lock(community, tenant).orElseThrow(() -> new ProtocolException("UNKNOWN_COMMUNITY", "Community not found"));
        Integer units = jdbc.queryForObject("select count(*) from ostris.unit_of_account where tenant_id=? and community_id=? and id=?", Integer.class, tenant, community, unit);
        if (units == null || units != 1) throw new ProtocolException("UNKNOWN_UNIT", "Unit not found in this community");

        var same = policies.findByTenantIdAndCommunityIdAndUnitIdAndPolicyDigest(tenant, community, unit, policyDigest);
        if (same.isPresent()) {
            if (same.get().getCreditFloor().compareTo(floor) != 0)
                throw new ProtocolException("POLICY_DIGEST_REUSED", "This decision digest already set a different credit floor");
            return view(same.get());
        }
        List<AccountEntity> individuals = accounts.lockIndividuals(tenant, community, unit);
        individuals.forEach(account -> account.applyCreditFloor(floor));
        int version = policies.findFirstByTenantIdAndCommunityIdAndUnitIdOrderByPolicyVersionDesc(tenant, community, unit)
            .map(CreditFloorPolicyEntity::getPolicyVersion).orElse(0) + 1;
        var saved = policies.saveAndFlush(new CreditFloorPolicyEntity(UuidV7.generate(), tenant, community, unit, version, floor,
            policyReference.trim(), policyDigest, individuals.size(), actor, Instant.now().truncatedTo(ChronoUnit.MICROS)));
        return view(saved);
    }

    /** The policy in force for this unit, if the community ever set one. */
    @Transactional(readOnly = true)
    public Optional<CreditFloorPolicy> current(UUID tenant, UUID community, UUID unit) {
        return policies.findFirstByTenantIdAndCommunityIdAndUnitIdOrderByPolicyVersionDesc(tenant, community, unit).map(CreditFloorPolicyService::view);
    }

    /** Every policy this unit had, newest first. */
    @Transactional(readOnly = true)
    public List<CreditFloorPolicy> history(UUID tenant, UUID community, UUID unit) {
        return policies.findByTenantIdAndCommunityIdAndUnitIdOrderByPolicyVersionDesc(tenant, community, unit).stream().map(CreditFloorPolicyService::view).toList();
    }

    private static CreditFloorPolicy view(CreditFloorPolicyEntity p) {
        return new CreditFloorPolicy(p.getId(), p.getCommunityId(), p.getUnitId(), p.getPolicyVersion(), p.getCreditFloor().toString(),
            p.getPolicyReference(), p.getPolicyDigest(), p.getAccountsUpdated(), p.getSetBy(), p.getSetAt());
    }

    /** Amounts in minor units as decimal strings, like every other osTRIS amount on the wire. */
    public record CreditFloorPolicy(UUID policyId, UUID communityId, UUID unitId, int version, String creditFloor,
        String policyReference, String policyDigest, int accountsUpdated, UUID setBy, Instant setAt) {}
}
