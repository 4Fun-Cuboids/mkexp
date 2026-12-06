SERVER_DIR := dev-server
PLUGINS_DIR := $(SERVER_DIR)/plugins
PAPER_JAR := $(SERVER_DIR)/paper.jar
BUILT_JAR := build/libs/MkExp-1.0.0.jar
SERVER_PLUGIN := $(PLUGINS_DIR)/MkExp-1.0.0.jar
SERVER_PID := $(SERVER_DIR)/server.pid

.PHONY: build server stop clean

build: $(BUILT_JAR)

$(BUILT_JAR): $(shell find src -type f) build.gradle.kts settings.gradle.kts
	./gradlew build

$(SERVER_DIR) $(PLUGINS_DIR):
	mkdir -p $@

$(SERVER_DIR)/eula.txt: | $(SERVER_DIR)
	echo "eula=true" > $@

$(PAPER_JAR): | $(SERVER_DIR)
	curl -fL -o $@ "$$(curl -fsSL https://fill.papermc.io/v3/projects/paper/versions/26.3/builds/latest | jq -r '.downloads."server:default".url')"

$(SERVER_PLUGIN): $(BUILT_JAR) | $(PLUGINS_DIR)
	cp $< $@

$(SERVER_PID): $(SERVER_PLUGIN) | $(SERVER_DIR)/eula.txt $(PAPER_JAR)
	@$(MAKE) --no-print-directory stop
	printf "online-mode=false\nwhite-list=false\nenforce-whitelist=false\n" > $(SERVER_DIR)/server.properties
	cd $(SERVER_DIR) && { java -Xms1G -Xmx2G -jar paper.jar --nogui > server.log 2>&1 & echo $$! > server.pid; }

server: $(SERVER_PID)

stop:
	@if [ -f $(SERVER_PID) ]; then \
		pid=$$(cat $(SERVER_PID)); \
		kill $$pid 2>/dev/null || true; \
		while kill -0 $$pid 2>/dev/null; do sleep 0.5; done; \
		rm -f $(SERVER_PID); \
	fi

clean:
	./gradlew clean
