package es.idynamicsax.ostris.persistence;
import java.util.*;
import org.springframework.data.jpa.repository.JpaRepository;
public interface CreditFloorPolicyRepository extends JpaRepository<CreditFloorPolicyEntity,UUID> {
 Optional<CreditFloorPolicyEntity> findFirstByTenantIdAndCommunityIdAndUnitIdOrderByPolicyVersionDesc(UUID tenantId, UUID communityId, UUID unitId);
 Optional<CreditFloorPolicyEntity> findByTenantIdAndCommunityIdAndUnitIdAndPolicyDigest(UUID tenantId, UUID communityId, UUID unitId, String policyDigest);
 List<CreditFloorPolicyEntity> findByTenantIdAndCommunityIdAndUnitIdOrderByPolicyVersionDesc(UUID tenantId, UUID communityId, UUID unitId);
}
