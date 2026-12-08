# Cloud Android testing: Denyut's note

Status: the vendor facts (Genymotion SaaS, Firebase Test Lab with its deprecation and 2027-09-30 shutdown, AWS Device Farm) moved to Kaji on 8 Dec 2026, into the [mobile-agent-testers page](https://vanipy.com/kaji/mobile-agent-testers/#other-hosted-options). Prices and limits were read 16 Nov 2026; nothing was signed up for or run. This file keeps Denyut's practical points.

## Practical points, unchanged

- All three hosted options need an account, and the paid routes need a payment method. The free tiers have daily or one-time limits.
- Use synthetic data only on shared hosted devices.
- Free local alternatives (an emulator, an owned device) avoid account and billing questions but need the right host CPU or virtualization support.
- Genymotion bills per active minute with no cap: a device left running keeps billing, so an explicit stop is part of any run.
