# Security policy

## Supported versions

Only the latest release is supported. Please check that the problem still
occurs on the latest release before reporting it.

## Reporting a vulnerability

Use GitHub's private vulnerability reporting: open the repository's
**Security** tab and click **Report a vulnerability**. Please do not open a
public issue for a security problem.

Do not put real API keys, OAuth tokens, email addresses or thread content in a
report. If a proof of concept needs a credential, use a throwaway one and
redact it.

## Scope

This policy covers the Android app in this repository: its source and the
release APK. It does not cover Exa's services (API, MCP server, sign-in or
website); report problems with those to Exa.

## What to include

- App version (Settings → About → Version) and build type (release, fixture or
  debug).
- Android version and device model.
- Steps to reproduce, what you expected, what happened, and the impact.
- Relevant logs, with credentials, email addresses and thread content removed.

## Security model

- The Exa credential (OAuth tokens or an API key) is encrypted with AES-256-GCM
  under a key held in the Android Keystore and stored in the app's no-backup
  directory. Cloud backup and device-to-device transfer of the app's data are
  disabled.
- API, MCP and OAuth requests go to Exa's hosts (`api.exa.ai`, `mcp.exa.ai`,
  `auth.exa.ai`). The app has no server of its own, no analytics and no ads.
- Source favicons, article images and the account picture load directly from
  the sites that host them, not through Exa.
- The `fixture` build type is a local test build: it sends Exa requests over
  plain HTTP to a fixture server on the developer's machine and is not
  published.
