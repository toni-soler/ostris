package es.idynamicsax.ostris.api;

import es.idynamicsax.idax.security.CurrentUser;
import es.idynamicsax.idax.tenant.TenantContext;
import es.idynamicsax.ostris.service.CreditFloorPolicyService;
import es.idynamicsax.ostris.service.CreditFloorPolicyService.CreditFloorPolicy;
import es.idynamicsax.ostris.service.ProvisioningService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.*;
import java.math.BigInteger;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

/**
 * A community's governed credit floor for one unit (CreditFloorPolicyService). Setting it is a
 * community-management act that must name the decision that adopted it; reading it is discovery.
 */
@RestController @RequestMapping("/api/ostris/communities/{community}/units/{unit}/credit-floor")
public class CreditFloorController {
    private final CreditFloorPolicyService policies;
    public CreditFloorController(CreditFloorPolicyService policies) { this.policies = policies; }
    private UUID tenant() { return TenantContext.get().getTenantId(); }

    @PutMapping @PreAuthorize("@permissionService.hasPermission('OSTRIS_COMMUNITY_MANAGE')")
    CreditFloorPolicy set(@PathVariable UUID community, @PathVariable UUID unit, @Valid @RequestBody SetRequest r,
            @AuthenticationPrincipal CurrentUser user) {
        UUID actor = user == null || user.isService() ? null : user.getUserId();
        return policies.set(tenant(), community, unit, r.creditFloor(), r.policyReference(), r.policyDigest(), actor);
    }

    /** The policy in force, or the default every activation gets while the community has none. */
    @GetMapping @PreAuthorize("@permissionService.hasPermission('OSTRIS_DISCOVERY_READ')")
    ResponseEntity<CurrentView> current(@PathVariable UUID community, @PathVariable UUID unit) {
        var current = policies.current(tenant(), community, unit);
        return ResponseEntity.ok(current.map(p -> new CurrentView(p.creditFloor(), true, p))
            .orElseGet(() -> new CurrentView(ProvisioningService.DEFAULT_CREDIT_FLOOR.toString(), false, null)));
    }

    @GetMapping("/history") @PreAuthorize("@permissionService.hasPermission('OSTRIS_DISCOVERY_READ')")
    List<CreditFloorPolicy> history(@PathVariable UUID community, @PathVariable UUID unit) {
        return policies.history(tenant(), community, unit);
    }

    public record SetRequest(@NotNull BigInteger creditFloor, @NotBlank @Size(max = 200) String policyReference,
        @NotBlank @Pattern(regexp = "^[0-9a-f]{64}$") String policyDigest) {}
    public record CurrentView(String creditFloor, boolean governed, CreditFloorPolicy policy) {}
}
