# Compose-service

De Compose-service draait als gebruikersservice van `thomas`. Als linger aan
staat, start de gebruikersservice ook zonder dat de gebruiker hoeft in te
loggen, dus bij het inschakelen van de Pi.

Controleer of linger al aanstaat en zet eventueel aan als `Linger=no` toont:

```sh
loginctl show-user thomas -p Linger
sudo loginctl enable-linger thomas
```

## Gebruikersservice installeren

Voer de volgende commando's op de Pi uit als `thomas`:

```sh
mkdir -p ~/.config/systemd/user
cp /home/thomas/raspberry-pi/compose-service/compose.service ~/.config/systemd/user/compose.service
systemctl --user daemon-reload
systemctl --user enable compose.service
sudo reboot
```

Na de herstart voert de service het script
`/home/thomas/raspberry-pi/compose-service/start.sh` uit.
Controleer na het inloggen de status of bekijk de log:

```sh
systemctl --user status compose.service
journalctl --user -u compose.service -b -f
```
