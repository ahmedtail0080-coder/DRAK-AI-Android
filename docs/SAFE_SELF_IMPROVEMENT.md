# Safe self-improvement

DRAK's self-review is deliberately evidence-driven and propose-only.

## Current analysis

ImprovementAdvisor operates on the latest redacted local tool-log rows. It summarizes repeated failures, timeouts, and results that were executed but not independently verified. User denials and disabled tools are counted separately and are not diagnosed as software defects.

## Safety boundary

The analyzer is deterministic and local-only. It does not call a provider, execute a tool, write a file, create a branch, change permissions, rotate signing keys, or alter user data. A recommendation is not an execution.

The existing AgentOrchestrator provides plan -> visible approval -> ordered execution with recorded outcomes. Existing workspace ChangeGate requires a preview, explicit approval, a backup, stale-preview rejection, read-back verification, and rollback on mismatch before replacing a file. These protections remain mandatory for any future code-change flow. A production app change must be tested on a separate Git branch and reviewed by the owner before merge.

## Not yet implemented by this slice

Automatic isolated branch creation, automatic building/testing of arbitrary generated patches, side-by-side visual capture, and unattended promotion are not provided. The analyzer must not claim that these actions happened. No free-form shell execution is added.
