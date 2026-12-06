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

$(SERVER_PID): | $(SERVER_DIR)/eula.txt $(PAPER_JAR) $(SERVER_PLUGIN)
	@trap 'rm -f $(CURDIR)/$@' EXIT INT TERM; \
	cd $(SERVER_DIR) && sh -c 'echo $$$$ > "$$1"; shift; exec "$$@"' _ $(CURDIR)/$@ java -Xms1G -Xmx2G -jar paper.jar --nogui

server: $(SERVER_DIR)/eula.txt $(PAPER_JAR) $(SERVER_PLUGIN) $(SERVER_PID)

stop:
	@test ! -f $(SERVER_PID) || { kill $$(cat $(SERVER_PID)) 2>/dev/null || true; rm -f $(SERVER_PID); }

clean:
	./gradlew clean
