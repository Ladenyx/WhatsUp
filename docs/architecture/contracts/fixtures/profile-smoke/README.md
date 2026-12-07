# U-03 basic profile API smoke checks

Run against a disposable local database and two test sessions: `userToken` from `USER_CLIENT` and `adminToken` from `ADMIN_APP`. This collection changes the current user's profile, checks persistence/validation/scope and restores its original writable fields at the end. An interrupted run may leave the smoke profile, so do not use real accounts.

Create a private local environment file outside the repository (permissions `0600`) with the base URL and disposable tokens. Use this schema; replace placeholders only in your private file:

```yaml
name: Local U03
values:
  - key: baseUrl
    value: 'http://127.0.0.1:8080/api/v1'
  - key: userToken
    value: '<USER_CLIENT test token>'
  - key: adminToken
    value: '<ADMIN_APP test token>'
```

```sh
postman collection lint docs/architecture/contracts/fixtures/profile-smoke
postman environment lint /tmp/profile-local.environment.yaml
postman collection run docs/architecture/contracts/fixtures/profile-smoke \
  -e /tmp/profile-local.environment.yaml \
  --no-report-events --output /tmp/chatsystem-profile-smoke-results
```

Do not save tokens in this directory. The CLI may save request headers in its output report: keep reports local, restrict access, and redact credentials before sharing. These checks exercise a real Server when one is supplied, not a generated mock. They do not cover email verification or prove the JavaFX UI works.
