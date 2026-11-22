# Mock Billers

Planned mock biller servers for integration testing.

| Biller    | Service            | Protocol               | Status             |
|-----------|--------------------|------------------------|--------------------|
| ElectroCo | Electricity bills  | REST / JSON            | Planned            |
| AquaCo    | Water bills        | SOAP-style XML / HTTP  | Planned            |
| TopUpNet  | Mobile top-up      | REST / JSON (async)    | Planned            |
| NetCo     | Internet bills     | Daily batch CSV        | Future / Optional  |

Each mock will be a small standalone application that follows the biller
contract in `docs/context/billers.md` and can be configured to fail on
purpose for testing hard cases.
