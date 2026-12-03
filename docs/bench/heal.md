# Senfo Bench: Heal

16 of 16 injected faults recovered, 0 lost data, 0 model tokens spent.

| Fault | Recovered | How |
|---|---|---|
| plugin throws during canary | yes | canary rollback |
| plugin fails after canary | yes | rollback |
| network drops mid-request | yes | retry x3 |
| plugin floods a bridge call | yes | rate limit, plugin kept |
| bad harness pack | yes | validation |
| pack that scores worse | yes | eval gate |
| pack regresses after going live | yes | rollback |
| crash loop on start | yes | safe mode + bisection (2 runs) |
| rescue file garbled | yes | starts anyway |
| corrupt database | yes | restored nightly copy |
| malformed model output | yes | rewrite with feedback |
| plugin uses eval | yes | gate |
| plugin wants the mic | yes | waits for the user |
| plugin hangs | yes | sandbox timeout + canary rollback |
| plugin calls an undeclared power | yes | runtime check + rollback |
| harmful lesson | yes | bandit drop |
