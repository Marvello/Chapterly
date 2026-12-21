GRADLE ?= ./gradlew

.DEFAULT_GOAL := help

help: ## Show this help
	@grep -E '^[a-z-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-10s %s\n", $$1, $$2}'

build: ## Build the debug APK
	$(GRADLE) assembleDebug

test: ## Run unit tests
	$(GRADLE) testDebugUnitTest

lint: ## Run lint
	$(GRADLE) lintDebug

check: ## Run all checks
	$(GRADLE) check

clean: ## Clean build outputs
	$(GRADLE) clean

release: ## Test, bump version, build the signed APK, upload to Zealot (needs fastlane/.env + signing keys)
	bundle exec fastlane android release
