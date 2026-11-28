import settingsGradle from '../../android/settings.gradle.kts?raw';
import rootBuildGradle from '../../android/build.gradle.kts?raw';
import libsVersionsToml from '../../android/gradle/libs.versions.toml?raw';
import appBuildGradle from '../../android/app/build.gradle.kts?raw';
import proguardRules from '../../android/app/proguard-rules.pro?raw';
import androidManifest from '../../android/app/src/main/AndroidManifest.xml?raw';
import networkSecurityConfig from '../../android/app/src/main/res/xml/network_security_config.xml?raw';
import themesXml from '../../android/app/src/main/res/values/themes.xml?raw';
import icLauncherBgXml from '../../android/app/src/main/res/drawable/ic_launcher_background.xml?raw';
import icLauncherFgXml from '../../android/app/src/main/res/drawable/ic_launcher_foreground.xml?raw';
import icLauncherXml from '../../android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml?raw';
import icLauncherRoundXml from '../../android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml?raw';

import untrustedSourceFenceKt from '../../android/app/src/main/java/com/hyperresearch/android/security/UntrustedSourceFence.kt?raw';
import wikiLinkParserKt from '../../android/app/src/main/java/com/hyperresearch/android/security/WikiLinkParser.kt?raw';
import pipelineModelsKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/PipelineModels.kt?raw';
import qualityScorerKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/QualityScorer.kt?raw';
import sourceDeduplicatorKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/SourceDeduplicator.kt?raw';
import independenceAuditorKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/IndependenceAuditor.kt?raw';
import vaultGraphRankerKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/VaultGraphRanker.kt?raw';
import citeCheckerKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/CiteChecker.kt?raw';
import shipGateValidatorKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/ShipGateValidator.kt?raw';
import researchPipelineEngineKt from '../../android/app/src/main/java/com/hyperresearch/android/engine/ResearchPipelineEngine.kt?raw';

import entitiesKt from '../../android/app/src/main/java/com/hyperresearch/android/data/local/Entities.kt?raw';
import daoKt from '../../android/app/src/main/java/com/hyperresearch/android/data/local/HyperresearchDao.kt?raw';
import databaseKt from '../../android/app/src/main/java/com/hyperresearch/android/data/local/HyperresearchDatabase.kt?raw';
import vaultRepositoryKt from '../../android/app/src/main/java/com/hyperresearch/android/data/repository/VaultRepository.kt?raw';
import vaultMarkdownExporterKt from '../../android/app/src/main/java/com/hyperresearch/android/data/repository/VaultMarkdownExporter.kt?raw';
import settingsRepositoryKt from '../../android/app/src/main/java/com/hyperresearch/android/data/settings/SettingsRepository.kt?raw';

import academicSearchClientKt from '../../android/app/src/main/java/com/hyperresearch/android/network/AcademicSearchClient.kt?raw';
import oaRecoveryClientKt from '../../android/app/src/main/java/com/hyperresearch/android/network/OaRecoveryClient.kt?raw';
import webSearchClientKt from '../../android/app/src/main/java/com/hyperresearch/android/network/WebSearchClient.kt?raw';
import contentExtractorKt from '../../android/app/src/main/java/com/hyperresearch/android/network/ContentExtractor.kt?raw';
import llmClientKt from '../../android/app/src/main/java/com/hyperresearch/android/network/LlmClient.kt?raw';

import mcpModelsKt from '../../android/app/src/main/java/com/hyperresearch/android/mcp/McpModels.kt?raw';
import mcpSseServerKt from '../../android/app/src/main/java/com/hyperresearch/android/mcp/McpSseServer.kt?raw';
import mcpForegroundServiceKt from '../../android/app/src/main/java/com/hyperresearch/android/mcp/McpForegroundService.kt?raw';

import appClassKt from '../../android/app/src/main/java/com/hyperresearch/android/HyperresearchApplication.kt?raw';
import mainActivityKt from '../../android/app/src/main/java/com/hyperresearch/android/MainActivity.kt?raw';
import viewModelKt from '../../android/app/src/main/java/com/hyperresearch/android/ui/HyperresearchViewModel.kt?raw';
import themeKt from '../../android/app/src/main/java/com/hyperresearch/android/ui/theme/Theme.kt?raw';
import dashboardScreenKt from '../../android/app/src/main/java/com/hyperresearch/android/ui/screens/DashboardScreen.kt?raw';
import vaultExplorerScreenKt from '../../android/app/src/main/java/com/hyperresearch/android/ui/screens/VaultExplorerScreen.kt?raw';
import settingsScreenKt from '../../android/app/src/main/java/com/hyperresearch/android/ui/screens/SettingsScreen.kt?raw';

import untrustedTestKt from '../../android/app/src/test/java/com/hyperresearch/android/UntrustedSourceFenceTest.kt?raw';
import qualityTestKt from '../../android/app/src/test/java/com/hyperresearch/android/QualityScorerTest.kt?raw';
import citeCheckTestKt from '../../android/app/src/test/java/com/hyperresearch/android/CiteCheckerTest.kt?raw';
import pipelineTierTestKt from '../../android/app/src/test/java/com/hyperresearch/android/PipelineTierTest.kt?raw';
import wikiLinkGraphTestKt from '../../android/app/src/test/java/com/hyperresearch/android/WikiLinkGraphTest.kt?raw';
import shipGateValidatorTestKt from '../../android/app/src/test/java/com/hyperresearch/android/ShipGateValidatorTest.kt?raw';
import independenceAuditorTestKt from '../../android/app/src/test/java/com/hyperresearch/android/IndependenceAuditorTest.kt?raw';

export interface AndroidSourceFile {
  path: string;
  category: 'Gradle & Manifest' | 'MCP Server (Ktor SSE)' | '16-Step Pipeline Engine' | 'Room Vault & Settings' | 'Network & Security' | 'Jetpack Compose UI' | 'Unit Tests';
  content: string;
}

export const ANDROID_PROJECT_FILES: AndroidSourceFile[] = [
  { path: 'android/app/build.gradle.kts', category: 'Gradle & Manifest', content: appBuildGradle },
  { path: 'android/app/proguard-rules.pro', category: 'Gradle & Manifest', content: proguardRules },
  { path: 'android/gradle/libs.versions.toml', category: 'Gradle & Manifest', content: libsVersionsToml },
  { path: 'android/build.gradle.kts', category: 'Gradle & Manifest', content: rootBuildGradle },
  { path: 'android/settings.gradle.kts', category: 'Gradle & Manifest', content: settingsGradle },
  { path: 'android/app/src/main/AndroidManifest.xml', category: 'Gradle & Manifest', content: androidManifest },
  { path: 'android/app/src/main/res/xml/network_security_config.xml', category: 'Gradle & Manifest', content: networkSecurityConfig },
  { path: 'android/app/src/main/res/values/themes.xml', category: 'Gradle & Manifest', content: themesXml },
  { path: 'android/app/src/main/res/drawable/ic_launcher_background.xml', category: 'Gradle & Manifest', content: icLauncherBgXml },
  { path: 'android/app/src/main/res/drawable/ic_launcher_foreground.xml', category: 'Gradle & Manifest', content: icLauncherFgXml },
  { path: 'android/app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml', category: 'Gradle & Manifest', content: icLauncherXml },
  { path: 'android/app/src/main/res/mipmap-anydpi-v26/ic_launcher_round.xml', category: 'Gradle & Manifest', content: icLauncherRoundXml },

  { path: 'android/app/src/main/java/com/hyperresearch/android/mcp/McpSseServer.kt', category: 'MCP Server (Ktor SSE)', content: mcpSseServerKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/mcp/McpForegroundService.kt', category: 'MCP Server (Ktor SSE)', content: mcpForegroundServiceKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/mcp/McpModels.kt', category: 'MCP Server (Ktor SSE)', content: mcpModelsKt },

  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/ResearchPipelineEngine.kt', category: '16-Step Pipeline Engine', content: researchPipelineEngineKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/PipelineModels.kt', category: '16-Step Pipeline Engine', content: pipelineModelsKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/QualityScorer.kt', category: '16-Step Pipeline Engine', content: qualityScorerKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/SourceDeduplicator.kt', category: '16-Step Pipeline Engine', content: sourceDeduplicatorKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/IndependenceAuditor.kt', category: '16-Step Pipeline Engine', content: independenceAuditorKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/VaultGraphRanker.kt', category: '16-Step Pipeline Engine', content: vaultGraphRankerKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/CiteChecker.kt', category: '16-Step Pipeline Engine', content: citeCheckerKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/engine/ShipGateValidator.kt', category: '16-Step Pipeline Engine', content: shipGateValidatorKt },

  { path: 'android/app/src/main/java/com/hyperresearch/android/data/local/Entities.kt', category: 'Room Vault & Settings', content: entitiesKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/data/local/HyperresearchDao.kt', category: 'Room Vault & Settings', content: daoKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/data/local/HyperresearchDatabase.kt', category: 'Room Vault & Settings', content: databaseKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/data/repository/VaultRepository.kt', category: 'Room Vault & Settings', content: vaultRepositoryKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/data/repository/VaultMarkdownExporter.kt', category: 'Room Vault & Settings', content: vaultMarkdownExporterKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/data/settings/SettingsRepository.kt', category: 'Room Vault & Settings', content: settingsRepositoryKt },

  { path: 'android/app/src/main/java/com/hyperresearch/android/security/UntrustedSourceFence.kt', category: 'Network & Security', content: untrustedSourceFenceKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/security/WikiLinkParser.kt', category: 'Network & Security', content: wikiLinkParserKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/network/AcademicSearchClient.kt', category: 'Network & Security', content: academicSearchClientKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/network/OaRecoveryClient.kt', category: 'Network & Security', content: oaRecoveryClientKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/network/WebSearchClient.kt', category: 'Network & Security', content: webSearchClientKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/network/ContentExtractor.kt', category: 'Network & Security', content: contentExtractorKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/network/LlmClient.kt', category: 'Network & Security', content: llmClientKt },

  { path: 'android/app/src/main/java/com/hyperresearch/android/MainActivity.kt', category: 'Jetpack Compose UI', content: mainActivityKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/HyperresearchApplication.kt', category: 'Jetpack Compose UI', content: appClassKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/ui/HyperresearchViewModel.kt', category: 'Jetpack Compose UI', content: viewModelKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/ui/theme/Theme.kt', category: 'Jetpack Compose UI', content: themeKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/ui/screens/DashboardScreen.kt', category: 'Jetpack Compose UI', content: dashboardScreenKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/ui/screens/VaultExplorerScreen.kt', category: 'Jetpack Compose UI', content: vaultExplorerScreenKt },
  { path: 'android/app/src/main/java/com/hyperresearch/android/ui/screens/SettingsScreen.kt', category: 'Jetpack Compose UI', content: settingsScreenKt },

  { path: 'android/app/src/test/java/com/hyperresearch/android/UntrustedSourceFenceTest.kt', category: 'Unit Tests', content: untrustedTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/QualityScorerTest.kt', category: 'Unit Tests', content: qualityTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/CiteCheckerTest.kt', category: 'Unit Tests', content: citeCheckTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/PipelineTierTest.kt', category: 'Unit Tests', content: pipelineTierTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/WikiLinkGraphTest.kt', category: 'Unit Tests', content: wikiLinkGraphTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/ShipGateValidatorTest.kt', category: 'Unit Tests', content: shipGateValidatorTestKt },
  { path: 'android/app/src/test/java/com/hyperresearch/android/IndependenceAuditorTest.kt', category: 'Unit Tests', content: independenceAuditorTestKt },
];
