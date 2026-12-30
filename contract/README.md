# API contract samples

Real responses from Arion's API, one file per shape the app reads, recorded by
`backend/src/test/java/au/arion/ContractTest.java` from a race day built the real way: the
Ladbrokes fixtures loaded, analysed and resulted. Every file is checked from both sides:

- **Server:** `ContractTest` fetches each response again and fails if its shape differs from the
  sample: a field added, removed, or changed in kind (text, number, boolean, object, list).
- **App:** `frontend/test/contract_test.dart` parses each sample with the app's mappers.

`-free` files are what a client without a subscription receives. `frame-*` files are live stream
frames: `{event, data}`.

## Changing the contract on purpose

1. Change the DTO in `backend/.../<feature>/<Feature>Dto.java`.
2. `PG_BIN=… ./scripts/local.sh contract` records the samples again.
3. Update the app's mappers until `flutter test test/contract_test.dart` passes.
4. Commit the DTO, the samples and the app together.

Never edit a sample by hand: it would stop describing what the server sends.
