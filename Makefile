SERVER_DIR := dev-server
PLUGINS_DIR := $(SERVER_DIR)/plugins
PAPER_JAR := $(SERVER_DIR)/paper.jar
BUILT_JAR := build/libs/MkExp-1.0.0.jar
SERVER_PLUGIN := $(PLUGINS_DIR)/MkExp-1.0.0.jar

.PHONY: build server clean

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

server: $(SERVER_DIR)/eula.txt $(PAPER_JAR) $(SERVER_PLUGIN)
	@if pgrep -f "^java.*$(CURDIR)/$(PAPER_JAR)" >/dev/null; then \
		echo "Server is already running."; \
	else \
		cd $(SERVER_DIR) && exec java -Xms1G -Xmx2G -jar "$(CURDIR)/$(PAPER_JAR)" --nogui; \
	fi

clean:
	./gradlew clean
