package es.idynamicsax.ostris.persistence;

import jakarta.persistence.*;
import java.math.BigInteger;
import java.time.Instant;
import java.util.UUID;
import org.hibernate.annotations.Immutable;
import org.hibernate.annotations.JdbcTypeCode;
import org.hibernate.type.SqlTypes;

/** One version of a community unit's governed credit floor (V9). Append-only: the table rejects
 * updates and deletes, and Hibernate never issues one for an @Immutable entity. */
@Entity @Immutable
@Table(name = "credit_floor_policy", schema = "ostris")
public class CreditFloorPolicyEntity {
    @Id private UUID id;
    @Column(name="tenant_id", nullable=false) private UUID tenantId;
    @Column(name="community_id", nullable=false) private UUID communityId;
    @Column(name="unit_id", nullable=false) private UUID unitId;
    @Column(name="policy_version", nullable=false) private int policyVersion;
    @Column(name="credit_floor", precision=78, scale=0, nullable=false) private BigInteger creditFloor;
    @Column(name="policy_reference", nullable=false) private String policyReference;
    @Column(name="policy_digest", nullable=false, length=64) @JdbcTypeCode(SqlTypes.CHAR) private String policyDigest;
    @Column(name="accounts_updated", nullable=false) private int accountsUpdated;
    @Column(name="set_by") private UUID setBy;
    @Column(name="set_at", nullable=false) private Instant setAt;
    protected CreditFloorPolicyEntity() {}
    public CreditFloorPolicyEntity(UUID id, UUID tenantId, UUID communityId, UUID unitId, int policyVersion, BigInteger creditFloor,
            String policyReference, String policyDigest, int accountsUpdated, UUID setBy, Instant setAt) {
        this.id=id; this.tenantId=tenantId; this.communityId=communityId; this.unitId=unitId; this.policyVersion=policyVersion;
        this.creditFloor=creditFloor; this.policyReference=policyReference; this.policyDigest=policyDigest;
        this.accountsUpdated=accountsUpdated; this.setBy=setBy; this.setAt=setAt;
    }
    public UUID getId(){return id;} public UUID getCommunityId(){return communityId;} public UUID getUnitId(){return unitId;}
    public int getPolicyVersion(){return policyVersion;} public BigInteger getCreditFloor(){return creditFloor;}
    public String getPolicyReference(){return policyReference;} public String getPolicyDigest(){return policyDigest;}
    public int getAccountsUpdated(){return accountsUpdated;} public UUID getSetBy(){return setBy;} public Instant getSetAt(){return setAt;}
}
