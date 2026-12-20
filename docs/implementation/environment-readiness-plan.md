# Environment Readiness

Local → Development → QA → Staging → Production. Local uses mocks/synthetic data. Development runs CI and disposable integration data. QA runs controlled functional/security data. Staging mirrors production with provider sandboxes. Production uses restricted access, real providers, managed secrets, backups, dashboards, and alerts. Promotion requires the preceding gate, test report, security scan, migration compatibility review, smoke test, and named approver. No production data is copied to lower environments.
