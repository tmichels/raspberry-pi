# GitLab

GitLab is bereikbaar op `https://gitlab.thomasmichels.nl`. Git werkt ook via
SSH op poort `2222`. De proxy staat beide alleen toe vanaf localhost en
`192.168.178.0/24`.

## Container Registry

De Container Registry is bereikbaar op `https://registry.thomasmichels.nl` en
heeft een eigen hostname. Voeg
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

Configureer de GitLab-client in Keycloak:

| Instelling | Waarde |
|------------|--------|
| Client ID | `gitlab` |
| Client type | OpenID Connect |
| Client authentication | On |
| Standard flow | On |
| Implicit flow | Off |
| Direct access grants | Off |
| Valid redirect URIs | `https://gitlab.thomasmichels.nl/users/auth/openid_connect/callback` |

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
git remote set-url pi ssh://git@gitlab.thomasmichels.nl:2222/thomas/raspberry-pi.git
ssh -T -p 2222 git@gitlab.thomasmichels.nl #test verbinding
```

De host keys van GitLab staan in `gitlab/config/` en blijven behouden na een
herstart.

## Gegevens en onderhoud

Configuratie, logs en gegevens staan op de Pi in `gitlab/config/`,
`gitlab/logs/` en `gitlab/data/`.

## Dependency-updates met Renovate

Maak in GitLab een project access token met minimaal de rol Developer en de
scope `api`. Voeg dit onder **Settings > CI/CD > Variables** toe als
`RENOVATE_TOKEN`.
