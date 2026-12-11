BINARY = blikni

# The deploy target can be overridden: make deploy DEPLOY_HOST=user@server
DEPLOY_HOST    ?= martin@norasrv
DEPLOY_DIR     ?= /home/martin/blikni
DEPLOY_SERVICE ?= blikni
DEPLOY_PORT    ?= 8092
DEPLOY_STAMP   := $(shell date +%Y%m%d)

.PHONY: generate build run test deploy server-setup clean

generate:
	templ generate

# Static binary, so that it does not depend on the library versions on the server.
build: generate
	CGO_ENABLED=0 go build -o bin/$(BINARY) .

# the address can be changed: make run LISTEN_ADDR=:9000
run: build
	LISTEN_ADDR=$(LISTEN_ADDR) ./bin/$(BINARY)

test: generate
	go test ./...

# First time (and after changing deploy/blikni.service): directory and systemd service on the server.
# The port is set in the service file, DEPLOY_PORT is only used for the check after deploy.
server-setup:
	ssh $(DEPLOY_HOST) 'mkdir -p $(DEPLOY_DIR) .config/systemd/user'
	rsync -av deploy/blikni.service $(DEPLOY_HOST):.config/systemd/user/$(DEPLOY_SERVICE).service
	ssh $(DEPLOY_HOST) 'systemctl --user daemon-reload && systemctl --user enable $(DEPLOY_SERVICE) && { loginctl show-user "$$USER" -p Linger | grep -q yes || loginctl enable-linger "$$USER"; }'

# Stops the service, backs up the running binary (blikni-YYYYMMDD, the first one of the day),
# uploads the new one, starts the service and checks that it answers.
deploy: test build
	ssh $(DEPLOY_HOST) 'systemctl --user stop $(DEPLOY_SERVICE)'
	ssh $(DEPLOY_HOST) 'cd $(DEPLOY_DIR) && if [ -f $(BINARY) ]; then cp -pn $(BINARY) $(BINARY)-$(DEPLOY_STAMP) && echo "Backup: $(BINARY)-$(DEPLOY_STAMP)"; fi'
	rsync -av bin/$(BINARY) $(DEPLOY_HOST):$(DEPLOY_DIR)/
	ssh $(DEPLOY_HOST) 'systemctl --user start $(DEPLOY_SERVICE) && sleep 3 && systemctl --user --no-pager status $(DEPLOY_SERVICE) | head -5 && systemctl --user is-active --quiet $(DEPLOY_SERVICE) && curl -fsS -o /dev/null -w "HTTP %{http_code}\n" http://127.0.0.1:$(DEPLOY_PORT)/'

clean:
	rm -rf bin
