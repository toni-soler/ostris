-- Governed credit floor (STIR/FFM MVP 0.5, osTRIS side).
--
-- Until V9 a participant account's credit floor was a number fixed at activation, with no author
-- and no way to review it. A credit floor policy is set for one unit of one community by the
-- community's governance (the caller presents the reference and digest of the decision that
-- adopted it; osTRIS stores them, it does not interpret the governance). Setting a policy applies
-- the floor to every INDIVIDUAL account of that unit and becomes the default for later activations.
--
-- The policy history is append-only evidence: each row says which decision set which floor, when,
-- and how many accounts it changed. A floor that rises above an account's current balance never
-- debits it: the account simply cannot go further down until its balance recovers (incoming
-- amounts are always accepted, see JournalCommitService).

CREATE TABLE ostris.credit_floor_policy (
    id UUID PRIMARY KEY,
    tenant_id UUID NOT NULL REFERENCES idax_core.tenant(tenant_id),
    community_id UUID NOT NULL,
    unit_id UUID NOT NULL,
    policy_version INT NOT NULL CHECK (policy_version > 0),
    credit_floor NUMERIC(78,0) NOT NULL CHECK (credit_floor <= 0),
    policy_reference VARCHAR(200) NOT NULL,
    policy_digest CHAR(64) NOT NULL CHECK (policy_digest ~ '^[0-9a-f]{64}$'),
    accounts_updated INT NOT NULL CHECK (accounts_updated >= 0),
    set_by UUID,
    set_at TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (tenant_id, community_id, unit_id, policy_version),
    UNIQUE (tenant_id, community_id, unit_id, policy_digest),
    FOREIGN KEY (tenant_id, community_id) REFERENCES ostris.community(tenant_id, id),
    FOREIGN KEY (tenant_id, unit_id) REFERENCES ostris.unit_of_account(tenant_id, id)
);

CREATE TRIGGER trg_ostris_credit_floor_policy_immutable BEFORE UPDATE OR DELETE ON ostris.credit_floor_policy
    FOR EACH ROW EXECUTE FUNCTION ostris.reject_journal_mutation();

ALTER TABLE ostris.credit_floor_policy ENABLE ROW LEVEL SECURITY;
CREATE POLICY p_credit_floor_policy_admin ON ostris.credit_floor_policy
    FOR ALL TO idax_admin USING (true) WITH CHECK (true);
CREATE POLICY p_credit_floor_policy_app ON ostris.credit_floor_policy
    FOR ALL TO idax_app
    USING (tenant_id = NULLIF(current_setting('app.tenant_id',true),'')::uuid)
    WITH CHECK (tenant_id = NULLIF(current_setting('app.tenant_id',true),'')::uuid);

REVOKE UPDATE, DELETE ON ostris.credit_floor_policy FROM idax_app, idax_admin;
