# Migration and Release Plan

Every schema change is reviewed with its owning service, uses expand → backfill/dual-read → contract, is backward compatible with one deployed version, and has a tested rollback/forward-fix. Releases use semantic versions, feature flags, release notes, known issues, staged promotion, smoke tests, monitoring, and rollback to the prior artifact/configuration. Money and ride migrations require reconciliation evidence; never destructive-drop data without approved retention/legal review.
