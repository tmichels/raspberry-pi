# GitLab

Git werkt via HTTPS en via SSH op poort `2222`. De proxy staat beide alleen
toe vanaf localhost en `192.168.178.0/24`.
De relatieve URL `/gitlab` heeft volgens GitLab de status beta.

- [ ] Test `/gitlab/` en evt verhuizen naar `https://gitlab.thomasmichels.nl/` om het beta-subpad te vermijden.

## Container Registry

De Container Registry is bereikbaar op `https://registry.thomasmichels.nl` en
heeft een eigen hostname omdat GitLab onder `/gitlab` draait. Voeg
`registry.thomasmichels.nl` toe aan de lokale DNS die naar de Pi verwijst en
aan het TLS-certificaat; zie de [proxyhandleiding](../proxy/README.md#namen-en-certificaat).

Na het herstarten en herconfigureren van GitLab kun je met je GitLab-gebruikersnaam
en een access token met de scope `read_registry` en `write_registry` inloggen:

```sh
podman login registry.thomasmichels.nl
podman tag mijn-image:latest registry.thomasmichels.nl/groep/mijn-project:latest
podman push registry.thomasmichels.nl/groep/mijn-project:latest
```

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

Als beheerder inloggen met tijdelijk wachtwoord uit logging en `podman exec gitlab cat /etc/gitlab/initial_root_password`

## Pushen via SSH

```sh
git remote set-url pi ssh://git@thomasmichels.nl:2222/thomas/raspberry-pi.git
ssh -T -p 2222 git@thomasmichels.nl #test verbinding
```

De SSH-URL bevat geen `/gitlab`. De host keys van GitLab staan in
`gitlab/config/` en blijven behouden na een herstart.

## Gegevens en onderhoud

Configuratie, logs en gegevens staan op de Pi in `gitlab/config/`,
`gitlab/logs/` en `gitlab/data/`.

## Dependency-updates met Renovate

Maak in GitLab een project access token met minimaal de rol Developer en de
scope `api`. Voeg dit onder **Settings > CI/CD > Variables** toe als
`RENOVATE_TOKEN`.
