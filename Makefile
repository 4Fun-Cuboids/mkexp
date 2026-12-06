SERVER_DIR := dev-server
PAPER_JAR := $(SERVER_DIR)/paper.jar

.PHONY: build server clean

build:
	./gradlew build

$(SERVER_DIR)/eula.txt:
	@mkdir -p $(SERVER_DIR)
	@echo "eula=true" > $@

$(PAPER_JAR):
	@mkdir -p $(SERVER_DIR)
	curl -fL -o $@ "$$(curl -fsSL https://fill.papermc.io/v3/projects/paper/versions/26.3/builds/latest | jq -r '.downloads."server:default".url')"

server:
	@if pgrep -f "^java.*$(CURDIR)/$(PAPER_JAR)" >/dev/null; then \
		echo "Server is already running."; \
	else \
		$(MAKE) -s build $(SERVER_DIR)/eula.txt $(PAPER_JAR) && \
		mkdir -p $(SERVER_DIR)/plugins && \
		cp build/libs/MkExp-*.jar $(SERVER_DIR)/plugins/ && \
		cd $(SERVER_DIR) && exec java -Xms1G -Xmx2G -jar "$(CURDIR)/$(PAPER_JAR)" --nogui; \
	fi

clean:
	./gradlew clean
