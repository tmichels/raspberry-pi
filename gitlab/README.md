# GitLab

Gebruik Git via HTTPS.
De relatieve URL `/gitlab` heeft volgens GitLab de status beta.

- [ ] Test `/gitlab/` en evt verhuizen naar `https://gitlab.thomasmichels.nl/` om het beta-subpad te vermijden.

## Keycloak instellen

Maak in Keycloak een Gitlab client:

| Instelling | Waarde |
|------------|--------|
| Client ID | `gitlab` |
| Client type | OpenID Connect |
| Client authentication | On |
| Standard flow | On |
| Implicit flow | Off |
| Direct access grants | Off |
| Valid redirect URIs | `https://thomasmichels.nl/gitlab/users/auth/openid_connect/callback` |

GitLab maakt
bij de eerste Keycloak-aanmelding automatisch een eigen account aan voor iedere
geauthenticeerde gebruiker van deze realm.

Kopieer de client secret uit **Clients > gitlab > Credentials** op de Pi naar
een bestand:

```sh
cd /home/thomas/raspberry-pi
umask 077
nano gitlab/oidc-client-secret
chmod 600 gitlab/oidc-client-secret
```

Plak alleen de secret in het bestand. Zonder dit bestand kan GitLab niet
starten.

## Starten en automatisch opstarten

Update de compose:`podman-compose up -d gitlab`

Al beheerder inloggen met tijdelijk wachtwoord uit logging en `podman exec gitlab grep 'Password:' /etc/gitlab/initial_root_password
`
## Gegevens en onderhoud

Configuratie, logs en gegevens staan op de Pi in `gitlab/config/`,
`gitlab/logs/` en `gitlab/data/`. 