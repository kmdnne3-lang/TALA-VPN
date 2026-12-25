// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 TALA VPN contributors
//
// TALA VPN — a multi-engine Android VPN client.
// Architecture and engine supervision patterns are derived from the
// AGPL-3.0 projects AetherMobile (github.com/QW-AI-Code/Aether) and
// WayOut (github.com/justVisiting992/WayOut). Both are AGPL-3.0 licensed;
// consequently this project is distributed under AGPL-3.0-or-later.
// See THIRD_PARTY_NOTICES.md for the full attribution list.

pluginManagement {
    repositories {
        google {
            content {
                includeGroupByRegex("com\\.android.*")
                includeGroupByRegex("com\\.google.*")
                includeGroupByRegex("androidx.*")
            }
        }
        mavenCentral()
        gradlePluginPortal()
        // Fallback mirror (Google-hosted) so a transient Sonatype 403/429
        // cannot stop dependency resolution — pattern proven in Aether CI.
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        maven("https://maven-central.storage-download.googleapis.com/maven2/")
    }
}

rootProject.name = "TALA-VPN"

include(":app")
include(":core")
include(":vpn-service")
include(":engine-manager")
include(":aether-engine")
include(":wayout-integration")
include(":aimobix-integration")
include(":xray-core")
include(":profile-manager")
include(":subscription-manager")
include(":network-monitor")
include(":security-manager")
include(":diagnostics")
include(":settings")
include(":update-manager")
