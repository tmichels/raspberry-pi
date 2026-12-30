# Specificatie: proxyconfiguratie voor de journalstream

## Doel en scope

Dit document beschrijft de infrastructuurwijzigingen die nodig zijn om de SSE-stream
`GET /api/backend/journal/button-listener` betrouwbaar te laten werken. De
frontend-functionaliteit staat in `SPECS-journallogs.md`. Er zijn geen
backend-codewijzigingen nodig.

## Huidige keten

```
browser -> proxy/nginx.conf (host, :443, TLS)
        -> frontend/nginx.conf.template (pi-frontend, :8080)
        -> pi-backend (:8080)
```

Beide nginx-instanties moeten de stream ongebufferd doorgeven.

## Vereisten

### Browser naar host-proxy (`proxy/nginx.conf`)

- Schakel HTTP/2 in voor de `thomasmichels.nl`-server (`http2 on;`).
  HTTP/1.1 staat per host maar ongeveer zes gelijktijdige verbindingen toe en
  iedere open logstream gebruikt er één.
- Behoud `proxy_pass`, `proxy_buffering off;` en de bestaande
  `proxy_set_header`-regels (`Host`, `X-Forwarded-Proto`, `X-Forwarded-For`) in
  `location ~ ^/api/backend/journal/(button-listener|cd-rip)$`.
- Zet in dezelfde location `proxy_http_version 1.1;`,
  `proxy_set_header Connection "";` en `proxy_read_timeout` op een waarde ruim
  boven het heartbeat-interval (nu 5 seconden), bijvoorbeeld `1h`.
- De upstream blijft HTTP/1.1. nginx ondersteunt geen HTTP/2 richting een
  gewone `proxy_pass`-upstream.

### Host-proxy naar pi-frontend en pi-backend (`frontend/nginx.conf.template`)

- Voeg een aparte `location ~ ^/api/backend/journal/(button-listener|cd-rip)$` toe vóór
  `location /api/`, met:
  - `proxy_pass ${BACKEND_URL};`
  - `proxy_http_version 1.1;`
  - `proxy_buffering off;`
  - `proxy_connect_timeout 5s;`
  - `proxy_read_timeout` ruim boven het heartbeat-interval (bijvoorbeeld `1h`);
  - `proxy_set_header Connection "";`.
- De overige `/api/`-routes behouden `proxy_read_timeout 15s`.

## Verificatie

- Een stille stream met alleen heartbeats blijft minimaal 60 seconden open.
- Een `line`-event bereikt de browser direct, zonder merkbare vertraging, via de
  volledige keten.
- Open vier streams in aparte tabbladen en open daarnaast minstens drie andere
  tabbladen of API-requests naar `thomasmichels.nl`; de browser blokkeert niet
  op een verbindingslimiet en gebruikt HTTP/2 (`h2`).
- De backendlimiet van vier streams geeft nog steeds HTTP 503 via de proxyketen.
- Overige API-routes werken ongewijzigd.

## Documentatie

Werk na implementatie `proxy/README.md` en `frontend/README.md` alleen bij met
de huidige situatie voor zover die voor de gebruiker merkbaar is, beknopt en
zonder vanzelfsprekendheden bij normaal gebruik.
