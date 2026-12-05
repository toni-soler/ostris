package es.idynamicsax.ostris.service;

import static org.junit.jupiter.api.Assertions.*;

import es.idynamicsax.ostris.config.OstrisFlywayConfig;
import es.idynamicsax.ostris.core.*;
import java.math.BigInteger;
import java.security.*;
import java.util.*;
import org.junit.jupiter.api.*;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.*;
import org.springframework.boot.autoconfigure.*;
import org.springframework.boot.autoconfigure.domain.EntityScan;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.*;
import org.springframework.data.jpa.repository.config.EnableJpaRepositories;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.*;

/**
 * The governed credit floor (V9 / CreditFloorPolicyService): a policy applies to the unit's
 * individual accounts and to later activations, keeps the decision it came from, is idempotent per
 * decision, is append-only, and never moves a balance - an account left below a raised floor can
 * still receive, but cannot pay further.
 */
@Testcontainers(disabledWithoutDocker = true)
@SpringBootTest(classes = CreditFloorPolicyPostgresTest.TestApp.class, webEnvironment = SpringBootTest.WebEnvironment.NONE)
class CreditFloorPolicyPostgresTest {
    @SpringBootConfiguration @EnableAutoConfiguration @EntityScan("es.idynamicsax.ostris.persistence") @EnableJpaRepositories("es.idynamicsax.ostris.persistence")
    @Import({OstrisFlywayConfig.class, es.idynamicsax.ostris.security.OperationApprovalGate.class, ProvisioningService.class, DiscoveryService.class,
        CreditFloorPolicyService.class, ProposalAuthorizationService.class, JournalCommitService.class, OutboxProtocolEventProofService.class})
    static class TestApp { @Bean com.fasterxml.jackson.databind.ObjectMapper objectMapper() { return new com.fasterxml.jackson.databind.ObjectMapper(); } }

    @Container static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("postgres:17").withDatabaseName("ostris").withUsername("postgres").withPassword("test").withInitScript("postgres-init.sql");
    @DynamicPropertySource static void properties(org.springframework.test.context.DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", POSTGRES::getJdbcUrl); r.add("spring.datasource.username", POSTGRES::getUsername); r.add("spring.datasource.password", POSTGRES::getPassword);
        r.add("spring.jpa.hibernate.ddl-auto", () -> "validate"); // as in production: the entities must match V9 r.add("spring.flyway.enabled", () -> "false");
    }

    @Autowired ProvisioningService provisioning;
    @Autowired DiscoveryService discovery;
    @Autowired CreditFloorPolicyService policies;
    @Autowired ProposalAuthorizationService transactions;
    @Autowired JdbcTemplate jdbc;
    static final UUID TENANT = UUID.randomUUID();
    static final String DECISION_A = "a".repeat(64), DECISION_B = "b".repeat(64), DECISION_C = "c".repeat(64);

    @BeforeEach void tenant() { jdbc.update("insert into idax_core.tenant values(?) on conflict do nothing", TENANT); }

    record Party(UUID accountId, UUID credentialId, KeyPair key) {}
    Party activate(UUID community, UUID unit, String name) throws Exception {
        KeyPair key = KeyPairGenerator.getInstance("Ed25519").generateKeyPair();
        var result = provisioning.activateParticipant(TENANT, community, name, unit, rawPublic(key), null, UUID.randomUUID());
        return new Party(result.accountId(), result.credentialId(), key);
    }
    String floor(UUID community, Party party) { return discovery.account(TENANT, community, party.accountId()).creditFloor(); }

    @Test void aPolicyAppliesToEveryIndividualAccountAndToLaterActivations() throws Exception {
        var community = provisioning.createCommunity(TENANT, "Floors").communityId();
        var unit = provisioning.createUnit(TENANT, community, "FLR", 2).unitId();
        Party ana = activate(community, unit, "Ana");
        assertEquals("-100000", floor(community, ana), "no policy yet: the historical default");
        assertTrue(policies.current(TENANT, community, unit).isEmpty());

        UUID author = UUID.randomUUID();
        var policy = policies.set(TENANT, community, unit, new BigInteger("-20000"), "STIR credit floor policy v1", DECISION_A, author);
        assertEquals(1, policy.version());
        assertEquals("-20000", policy.creditFloor());
        assertEquals(1, policy.accountsUpdated());
        assertEquals("STIR credit floor policy v1", policy.policyReference());
        assertEquals(DECISION_A, policy.policyDigest());
        assertEquals(author, policy.setBy());
        assertEquals("-20000", floor(community, ana));

        Party pedro = activate(community, unit, "Pedro");
        assertEquals("-20000", floor(community, pedro), "a later activation gets the governed floor");

        var second = policies.set(TENANT, community, unit, new BigInteger("-30000"), "STIR credit floor policy v2", DECISION_B, author);
        assertEquals(2, second.version());
        assertEquals(2, second.accountsUpdated());
        assertEquals(List.of(2, 1), policies.history(TENANT, community, unit).stream().map(CreditFloorPolicyService.CreditFloorPolicy::version).toList());
    }

    @Test void theSameDecisionIsIdempotentAndCannotSetAnotherNumber() {
        var community = provisioning.createCommunity(TENANT, "Retry").communityId();
        var unit = provisioning.createUnit(TENANT, community, "RTY", 2).unitId();
        var first = policies.set(TENANT, community, unit, new BigInteger("-5000"), "decision", DECISION_A, null);
        var again = policies.set(TENANT, community, unit, new BigInteger("-5000"), "decision", DECISION_A, null);
        assertEquals(first.policyId(), again.policyId());
        assertEquals(1, policies.history(TENANT, community, unit).size());
        var reused = assertThrows(ProtocolException.class, () -> policies.set(TENANT, community, unit, new BigInteger("-6000"), "decision", DECISION_A, null));
        assertEquals("POLICY_DIGEST_REUSED", reused.code());
    }

    @Test void invalidPoliciesAndForeignUnitsAreRefused() {
        var community = provisioning.createCommunity(TENANT, "Refusals").communityId();
        var unit = provisioning.createUnit(TENANT, community, "REF", 2).unitId();
        var other = provisioning.createCommunity(TENANT, "Other").communityId();
        assertEquals("INVALID_CREDIT_FLOOR", assertThrows(ProtocolException.class, () -> policies.set(TENANT, community, unit, BigInteger.ONE, "d", DECISION_A, null)).code());
        assertEquals("INVALID_REQUEST", assertThrows(ProtocolException.class, () -> policies.set(TENANT, community, unit, BigInteger.ZERO, " ", DECISION_A, null)).code());
        assertEquals("INVALID_REQUEST", assertThrows(ProtocolException.class, () -> policies.set(TENANT, community, unit, BigInteger.ZERO, "d", "XYZ", null)).code());
        assertEquals("UNKNOWN_UNIT", assertThrows(ProtocolException.class, () -> policies.set(TENANT, other, unit, BigInteger.ZERO, "d", DECISION_A, null)).code());
    }

    @Test void theHistoryIsAppendOnly() {
        var community = provisioning.createCommunity(TENANT, "History").communityId();
        var unit = provisioning.createUnit(TENANT, community, "HST", 2).unitId();
        var policy = policies.set(TENANT, community, unit, new BigInteger("-100"), "d", DECISION_A, null);
        assertThrows(Exception.class, () -> jdbc.update("update ostris.credit_floor_policy set credit_floor=0 where id=?", policy.policyId()));
        assertThrows(Exception.class, () -> jdbc.update("delete from ostris.credit_floor_policy where id=?", policy.policyId()));
    }

    @Test void aRaisedFloorStopsFurtherPaymentsButNeverIncomingOnes() throws Exception {
        var community = provisioning.createCommunity(TENANT, "Raise").communityId();
        var unit = provisioning.createUnit(TENANT, community, "RSE", 2).unitId();
        Party ana = activate(community, unit, "Ana"), pedro = activate(community, unit, "Pedro");
        exchange(community, unit, ana, pedro, 50000);
        assertEquals("-50000", discovery.account(TENANT, community, ana.accountId()).balanceProjection());

        policies.set(TENANT, community, unit, new BigInteger("-20000"), "tighter floor", DECISION_C, null);
        assertEquals("-50000", discovery.account(TENANT, community, ana.accountId()).balanceProjection(), "no balance is moved by a policy");

        var refused = assertThrows(ProtocolException.class, () -> exchange(community, unit, ana, pedro, 100));
        assertEquals("CREDIT_FLOOR_EXCEEDED", refused.code());
        exchange(community, unit, pedro, ana, 1000);
        assertEquals("-49000", discovery.account(TENANT, community, ana.accountId()).balanceProjection(), "receiving is always possible");
    }

    void exchange(UUID community, UUID unit, Party payer, Party payee, long amount) throws Exception {
        UUID tx = UUID.randomUUID();
        transactions.propose(new CommitTransactionCommand(TENANT, community, unit, tx, TransactionPurpose.EXCHANGE,
            List.of(new CommitTransactionCommand.Entry(payer.accountId(), Long.toString(-amount)), new CommitTransactionCommand.Entry(payee.accountId(), Long.toString(amount))), Map.of(), null));
        OstrisWireCodec wire = new OstrisWireCodec();
        byte[] message = wire.authorizationMessage(wire.parse(discovery.transaction(TENANT, tx).authorizationPayload()));
        transactions.addAccountEvidence(TENANT, tx, payer.accountId(), payer.credentialId(), sign(message, payer.key()));
        transactions.addAccountEvidence(TENANT, tx, payee.accountId(), payee.credentialId(), sign(message, payee.key()));
        transactions.commit(TENANT, tx);
    }

    static String rawPublic(KeyPair pair) {
        byte[] encoded = pair.getPublic().getEncoded();
        return Base64.getUrlEncoder().withoutPadding().encodeToString(Arrays.copyOfRange(encoded, encoded.length - 32, encoded.length));
    }
    static String sign(byte[] message, KeyPair pair) throws Exception {
        Signature s = Signature.getInstance("Ed25519"); s.initSign(pair.getPrivate()); s.update(message);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(s.sign());
    }
}
