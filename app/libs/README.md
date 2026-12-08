# Discord Social SDK Android AAR

Place `discord_partner_sdk.aar` (downloaded from the Discord Developer Portal under
**Discord Social SDK -> Downloads**) in this directory (`app/libs/discord_partner_sdk.aar`).

Required Discord Developer Portal configuration for application ID `1471263338934566972`:
1. Enable **Discord Social SDK** under *Discord Social SDK -> Getting Started*.
2. Under **OAuth2 -> General**, add the mobile redirect URI:
   `discord-1471263338934566972:/authorize/callback`
3. Enable **Public Client** under **OAuth2 -> General** (required for client-side PKCE `GetToken` / `RefreshToken` / `RevokeToken`).
