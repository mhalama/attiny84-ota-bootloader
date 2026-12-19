# Blikni

Small ATtiny84 projects for after-school tech clubs. The website is in Czech (`/`)
and English (`/en`).

Go, [templ](https://templ.guide), HTMX and Alpine.js. Design follows halama.eu.

```sh
make run                          # http://127.0.0.1:8082
make run LISTEN_ADDR=:9000        # another address
make test
```

After editing `*.templ` run `templ generate` (`make` does it).

Czech pages are in `internal/view/*.templ`, the English ones in `en_*.templ`.
Page addresses and the texts of the shared parts are in `internal/view/data.go`,
the project list in `internal/view/projects.go`. A change of content has to be
made in both languages.

HTMX 2.0.4 and Alpine.js 3.14.8 are in `static/js` and embedded into the binary.
Like halama.eu, the pages load Tailwind from `cdn.tailwindcss.com`, so they need
internet access.

`internal/proto` ports the encryption from `../rf433/sensor` to Go for the demo
on the sensor page. A test compares its output with the firmware code.

## Deploying to a server

```sh
make server-setup    # first time and after changing deploy/blikni.service
make deploy          # tests, build, upload and service restart
```

The `blikni` service (systemd `--user`) runs from `~/blikni` (`DEPLOY_DIR`) and
listens on port 8092 on all interfaces. Log: `journalctl --user -u blikni`.
