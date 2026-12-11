# Blikni

Malé projekty s ATtiny84 pro kroužky techniky. Seznam projektů je
v `internal/view/projects.go`.

Go, [templ](https://templ.guide), HTMX a Alpine.js. Design podle halama.eu.

```sh
make run                          # http://127.0.0.1:8080
make run LISTEN_ADDR=:9000        # jiná adresa
make test
```

Po úpravě `*.templ` je potřeba `templ generate` (dělá ho `make`).

HTMX 2.0.4 a Alpine.js 3.14.8 jsou v `static/js` a vkládají se do binárky.
Tailwind se stejně jako na halama.eu načítá z `cdn.tailwindcss.com`, stránky
tedy potřebují internet.

`internal/proto` přepisuje šifrování z `../attiny/sensor` do Go pro ukázku na
stránce senzoru. Test porovnává výstup s firmwarovým kódem.

## Nasazení na norasrv

```sh
make server-setup    # poprvé a po změně deploy/blikni.service
make deploy          # testy, build, nahrání a restart služby
```

Služba `blikni` (systemd `--user`) běží z `/home/martin/blikni` a poslouchá na
portu 8092 na všech rozhraních. Log: `journalctl --user -u blikni`.
