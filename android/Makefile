GRADLE ?= ./gradlew

.DEFAULT_GOAL := help

help: ## Show this help
	@grep -E '^[a-z-]+:.*?## ' $(MAKEFILE_LIST) | awk 'BEGIN {FS = ":.*?## "}; {printf "  %-10s %s\n", $$1, $$2}'

build: ## Build the debug APK
	$(GRADLE) assembleProductionDebug

test: ## Run unit tests
	$(GRADLE) testProductionDebugUnitTest

lint: ## Run lint
	$(GRADLE) lintProductionDebug

check: ## Run all checks
	$(GRADLE) check

clean: ## Clean build outputs
	$(GRADLE) clean

beta: ## Test, bump, build the signed beta APK, upload to Zealot (needs fastlane/.env + signing keys)
	bundle exec fastlane android beta

production: ## Same for the production APK
	bundle exec fastlane android production
