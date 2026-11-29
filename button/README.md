# Button listener-service

De button-listener draait als gebruikersservice van `thomas`. Als Linger aan staat, start de gebruikersservice ook zonder dat de gebruiker in hoeft te loggen (dus bij inschakelen pi zonder inlog).

Controleer of linger al aanstaat en zet eventueel aan als `Linger=no` toont:

```sh
loginctl show-user thomas -p Linger
sudo loginctl enable-linger thomas
```

## Gebruikersservice installeren

Voer de volgende commando's op de Pi uit als `thomas`. De gebruiker moet lid
zijn van de groep `input` om het inputapparaat te kunnen lezen. Lidmaatschap
van deze groep kan toegang geven tot andere inputapparaten, zoals toetsenborden.

```sh
sudo usermod -aG input thomas # Voeg thomas toe aan de groep input
mkdir -p ~/.config/systemd/user
cp /home/thomas/raspberry-pi/button/button-listener.service ~/.config/systemd/user/button-listener.service
systemctl --user daemon-reload
systemctl --user enable button-listener.service
sudo reboot
```

De herstart zorgt ervoor dat de gebruikersservice de groepsrechten van
`thomas` krijgt. Daarna start de listener automatisch, zonder SSH-login.
Controleer na het inloggen de status of bekijk de log:

```sh
systemctl --user status button-listener.service
journalctl --user -u button-listener.service -b -f
```
