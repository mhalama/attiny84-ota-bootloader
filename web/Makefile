BINARY = blikni

# Cíl nasazení lze přepsat: make deploy DEPLOY_HOST=uzivatel@server
DEPLOY_HOST    ?= martin@norasrv
DEPLOY_DIR     ?= /home/martin/blikni
DEPLOY_SERVICE ?= blikni
DEPLOY_PORT    ?= 8092
DEPLOY_STAMP   := $(shell date +%Y%m%d)

.PHONY: generate build run test deploy server-setup clean

generate:
	templ generate

# Statická binárka, aby nezávisela na verzi knihoven na serveru.
build: generate
	CGO_ENABLED=0 go build -o bin/$(BINARY) .

# adresu lze změnit: make run LISTEN_ADDR=:9000
run: build
	LISTEN_ADDR=$(LISTEN_ADDR) ./bin/$(BINARY)

test: generate
	go test ./...

# Poprvé (a po změně deploy/blikni.service): adresář a systemd služba na serveru.
# Port je v souboru služby, DEPLOY_PORT slouží jen ke kontrole po nasazení.
server-setup:
	ssh $(DEPLOY_HOST) 'mkdir -p $(DEPLOY_DIR) .config/systemd/user'
	rsync -av deploy/blikni.service $(DEPLOY_HOST):.config/systemd/user/$(DEPLOY_SERVICE).service
	ssh $(DEPLOY_HOST) 'systemctl --user daemon-reload && systemctl --user enable $(DEPLOY_SERVICE) && { loginctl show-user "$$USER" -p Linger | grep -q yes || loginctl enable-linger "$$USER"; }'

# Zastaví službu, zazálohuje běžící binárku (blikni-RRRRMMDD, první ten den),
# nahraje novou, službu spustí a zkusí, jestli odpovídá.
deploy: test build
	ssh $(DEPLOY_HOST) 'systemctl --user stop $(DEPLOY_SERVICE)'
	ssh $(DEPLOY_HOST) 'cd $(DEPLOY_DIR) && if [ -f $(BINARY) ]; then cp -pn $(BINARY) $(BINARY)-$(DEPLOY_STAMP) && echo "Záloha: $(BINARY)-$(DEPLOY_STAMP)"; fi'
	rsync -av bin/$(BINARY) $(DEPLOY_HOST):$(DEPLOY_DIR)/
	ssh $(DEPLOY_HOST) 'systemctl --user start $(DEPLOY_SERVICE) && sleep 3 && systemctl --user --no-pager status $(DEPLOY_SERVICE) | head -5 && systemctl --user is-active --quiet $(DEPLOY_SERVICE) && curl -fsS -o /dev/null -w "HTTP %{http_code}\n" http://127.0.0.1:$(DEPLOY_PORT)/'

clean:
	rm -rf bin
