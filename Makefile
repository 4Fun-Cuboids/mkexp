PAPER_VERSION := 26.3
SERVER_DIR := dev-server
PAPER_JAR := $(SERVER_DIR)/paper.jar
PID_FILE := $(SERVER_DIR)/.server.pid
MIN_MEM ?= 1G
MAX_MEM ?= 2G

.PHONY: build server clean

build:
	./gradlew build

$(SERVER_DIR)/eula.txt:
	@mkdir -p $(SERVER_DIR)
	@echo "eula=true" > $@
	@echo "Created $@"

$(PAPER_JAR):
	@mkdir -p $(SERVER_DIR)
	@echo "Downloading latest Paper $(PAPER_VERSION)..."
	@url=$$(curl -fsSL "https://fill.papermc.io/v3/projects/paper/versions/$(PAPER_VERSION)/builds/latest" | \
		if command -v jq >/dev/null 2>&1; then \
			jq -r '.downloads."server:default".url'; \
		else \
			python3 -c 'import json,sys; print(json.load(sys.stdin)["downloads"]["server:default"]["url"])'; \
		fi); \
	test -n "$$url" && test "$$url" != "null" || { echo "Failed to resolve Paper $(PAPER_VERSION) download URL"; exit 1; }; \
	curl -fL -o $@ "$$url"

server:
	@if [ -f "$(PID_FILE)" ] && kill -0 "$$(cat "$(PID_FILE)")" 2>/dev/null; then \
		echo "Dev server is already running (PID $$(cat "$(PID_FILE)"))."; \
		exit 0; \
	fi; \
	running_pid=$$(pgrep -f "^java.*$(CURDIR)/$(PAPER_JAR)" 2>/dev/null | head -n 1); \
	if [ -n "$$running_pid" ]; then \
		echo "Dev server is already running (PID $$running_pid)."; \
		exit 0; \
	fi; \
	$(MAKE) --no-print-directory build $(SERVER_DIR)/eula.txt $(PAPER_JAR) && \
	mkdir -p $(SERVER_DIR)/plugins && \
	cp build/libs/MkExp-*.jar $(SERVER_DIR)/plugins/ && \
	rm -f "$(PID_FILE)" && \
	echo "Starting Paper $(PAPER_VERSION) dev server..." && \
	trap 'rm -f "$(CURDIR)/$(PID_FILE)"' EXIT INT TERM && \
	(cd $(SERVER_DIR) && sh -c 'echo $$$$ > "$$1"; shift; exec "$$@"' _ "$(CURDIR)/$(PID_FILE)" \
		java -Xms$(MIN_MEM) -Xmx$(MAX_MEM) -jar "$(CURDIR)/$(PAPER_JAR)" --nogui)

clean:
	./gradlew clean
