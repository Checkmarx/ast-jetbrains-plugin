<img src="https://raw.githubusercontent.com/Checkmarx/ci-cd-integrations/main/.images/PluginBanner.jpg">
<br />
<div align="center">

[![Contributors][contributors-shield]][contributors-url]
[![Forks][forks-shield]][forks-url]
[![Stargazers][stars-shield]][stars-url]
[![Issues][issues-shield]][issues-url]
[![Install][install-shield]][install-url]
[![License][license-shield]][license-url]

</div>
<br />
<p align="center">
<a href="https://github.com/Checkmarx/ast-jetbrains-plugin">
<img src="https://raw.githubusercontent.com/Checkmarx/ci-cd-integrations/main/.images/cx_x_icon.png" alt="Logo" width="80" height="80" />
</a>
<h3 align="center">CHECKMARX-ONE-JETBRAINS-PLUGIN</h3>
<p align="center">
<a href="https://docs.checkmarx.com/en/34965-68734-installing-and-setting-up-the-checkmarx-one-jetbrains-pluging.html"><strong>Explore the docs »</strong></a>
<br />
<a href="https://plugins.jetbrains.com/plugin/17672-checkmarx-ast"><strong>Marketplace »</strong></a>
</p>
</p>

<p  align="center">
The Checkmarx One JetBrains plugin enables you to import results from a Checkmarx One scan directly into your IDE and run new scans from the IDE.
</p>
<br  />
<p  align="center">
<a  href="https://github.com/Checkmarx/ast-jetbrains-plugin/issues/new">Report Bug</a>
·
<a  href="https://github.com/Checkmarx/ast-jetbrains-plugin/issues/new">Request Feature</a>
</p>
<br>

<!-- TABLE OF CONTENTS -->
<details>
  <summary>Table of Contents</summary>
  <ol>
    <li><a href="#Overview">Overview</a></li>
    <li><a href="#key-features">Key Features</a></li>
    <li><a href="#prerequisites">Prerequisites</a></li>
    <li><a href="#Initial-Setup">Initial Setup</a></li>
    <li><a href="#usage">Usage</a></li>
    <li><a href="#local-development-setup">Local Development Setup</a></li>
    <li><a href="#Contribution">Contributing</a></li>
    <li><a href="#license">License</a></li>
    <li><a href="#contact">Contact</a></li>
    <li><a href="#feedback">Feedback</a></li>
  </ol>
</details>




# Overview

Checkmarx continues to spearhead the shift-left approach to AppSec by bringing our powerful AppSec tools into your IDE. This empowers developers to identify vulnerabilities and remediate them **as they code**. The Checkmarx One (AST) JetBrains plugin integrates seamlessly into your IDE, enabling you to access the full functionality of your Checkmarx One account (SAST, SCA, IaC Security and Secret Detection) directly from your IDE.

You can run new scans, or import results from scans run in your Checkmarx One account. Checkmarx provides detailed info about each vulnerability, including remediation recommendations and examples of effective remediation. The plugin enables you to navigate from a vulnerability to the relevant source code, so that you can easily zero-in on the problematic code and start working on remediation.

This extension also includes **​Checkmarx One Developer Assist**, an agentic AI tool that delivers real-time context-aware prevention, remediation, and guidance to developers inside the IDE.

> This plugin provides easy integration with JetBrains IDEs. It is officially supported for IntelliJ IDEA. It may work effectively for other JetBrains IDEs such as Rider, WebStorm, RubyMine, PyCharm, MPS, etc. However, Checkmarx does not guarantee full functionality and stability for these IDEs.

**GIF - Triaging Results in the IDE**
![Triaging Results in the IDE](https://raw.githubusercontent.com/Checkmarx/ci-cd-integrations/main/.images/JetBrains_Triaging_Results.gif "Triaging Results in the IDE")

**GIF - Running a Scan from the IDE**
![Running a Scan from the IDE](https://raw.githubusercontent.com/Checkmarx/ci-cd-integrations/main/.images/JetBrains_Running_Scans_From_IDE.gif "Running a Scan from the IDE")

## Key Features
- Access the full power of Checkmarx One (SAST, SCA, IaC Security, API Security, Container Security) directly from your IDE.
-   ASCA, a lightweight realtime source code scanner, enables developers to identify secure coding best practice violations in the file that they are working on **as they code**.
- Run a new scan from your IDE even before committing the code, or import scan results from your Checkmarx One account.
- Rescan an existing branch from your IDE or create a new branch in Checkmarx One for the local branch in your workspace.
- Provides actionable results including remediation recommendations. Navigate from results panel directly to the highlighted vulnerable code in the editor and get right down to work on the remediation.
- Connect to Checkmarx via API Key or OAuth user login flow
- Group and filter results.
- Triage results (by adjusting the severity and state and adding comments) directly from the JetBrains console (currently supported for SAST and IaC Security).
- Apply Auto Remediation to automatically remediate open source vulnerabilities, by updating to a non-vulnerable package version.
- Links to Codebashing lessons.
#### **Checkmarx One Developer Assist – AI guided remediation**
- An advanced security agent that delivers real-time context-aware prevention, remediation, and guidance to developers from the IDE.
- OSS Realtime scanner identifies risks in open source packages used in your project.
> COMING SOON - additional realtime scanners for identifying risks in container images, as well as exposed secrets and IaC risks.
- MCP-based agentic AI remediation.
- AI powered explanation of risk details



## Prerequisites

- You are running IntelliJ version 2022.2+
> Early versions of our plugin (2.0.16 and below) support JetBrains version 2021.1+ as well.
> If you are using a JetBrains IDE other than IntelliJ (**Note:** these are not officially supported), make sure that you are using a version based on IntelliJ version 2022.2+.
- You have access to Checkmarx One via:
- an **API key** (see [Generating an API Key](https://checkmarx.com/resource/documents/en/34965-68618-generating-an-api-key.html)), OR
- login credentials (Base URL, Tenant name, Username and Password).
> 🔑 **Note:** The following are the minimum required roles for accessing the full functionality of the IDE plugins:
>  - Checkmarx One composite role ast-scanner
>  - IAM role default-roles
     To use **Dev Assist**, you need the following additional prerequisites:
- A Checkmarx One account with a **Checkmarx One Assist** license
- The **Checkmarx MCP** must be activated for your tenant account in the Checkmarx One UI under **Settings → Plugins**. This must be done by an account admin.
- You must have **GitHub Copilot Chat  (AI Agent)** installed

## Initial Setup
- Verify that all prerequisites are in place.
- Install the **Checkmarx One** plugin and configure the settings as
  described [here](https://docs.checkmarx.com/en/34965-68734-installing-and-setting-up-the-checkmarx-one-jetbrains-pluging-68734.html#UUID-8d3bdd51-782c-2816-65e2-38d7529651c8_section-idm449017032697283334758018635).
> Note: To use Dev Assist, you may need to **Start** the Checkmarx MCP server.
**GIF – Installing and Setting Up the Plugin**
![Installing and Setting Up the Plugin](https://raw.githubusercontent.com/Checkmarx/ci-cd-integrations/main/.images/JetBrains_Installation_And_Initial_Setup.gif "Installing and Setting Up the Plugin")

## Usage
* To see how you can use our tool, please refer to the [Documentation](https://docs.checkmarx.com/en/34965-68736-using-the-checkmarx-one-jetbrains-plugin.html#UUID-54985b7e-78ae-a5e7-4afc-0195ed2c18b3)
* Learn about using Dev Assist [here](https://docs.checkmarx.com/en/34965-405960-checkmarx-one-developer-assist.html)


## Feedback
We’d love to hear your feedback! If you come across a bug or have a feature request, please let us know by submitting an issue in [GitHub Issues](https://github.com/Checkmarx/ast-jetbrains-plugin/issues).


## Local Development Setup

This guide covers the configuration a developer needs on their machine so that `./gradlew build` succeeds.

### Where dependencies come from

| Dependency | Repository | Credentials |
|------------|-----------|-------------|
| `com.checkmarx.ast:ast-cli-java-wrapper` | GitHub Packages — `https://maven.pkg.github.com/Checkmarx/ast-cli-java-wrapper` | GitHub username + PAT with `read:packages` |
| Everything else | Echo — `https://maven.echohq.com` | `ECHO_LIBRARIES_ACCESS_KEY` |
| IntelliJ Platform dependencies | `https://packages.jetbrains.team/maven/p/ij/intellij-dependencies` | none |

The repositories are declared in the root `build.gradle` (`allprojects { repositories { ... } }`). Each one is restricted
by group, so the wrapper is only ever resolved from GitHub Packages and never from Echo.

### Prerequisites

- Java 11 (Temurin or Zulu). Gradle itself may run on a newer JDK; the build compiles with `--release 11`.
- IntelliJ IDEA (Community or Ultimate).
- No separate Gradle install is needed. Use the wrapper (`./gradlew`).

### 1. GitHub Packages credentials (for `ast-cli-java-wrapper`)

1. Create a GitHub **personal access token (classic)** with the `read:packages` scope.
2. If the Checkmarx org enforces SAML SSO, authorize the token for the **Checkmarx** organization
   (GitHub -> Settings -> Developer settings -> Personal access tokens -> *Configure SSO*).
3. Export it as environment variables. The build reads `GITHUB_ACTOR` (username) and `GITHUB_TOKEN` (the PAT).

```bash
# macOS / Linux / Git Bash
export GITHUB_ACTOR=<your-github-username>
export GITHUB_TOKEN=<your-PAT-with-read:packages>
```

```powershell
# Windows PowerShell (current session)
$env:GITHUB_ACTOR = "<your-github-username>"
$env:GITHUB_TOKEN = "<your-PAT-with-read:packages>"

# Windows, permanent (restart terminal and IntelliJ afterwards)
setx GITHUB_ACTOR "<your-github-username>"
setx GITHUB_TOKEN "<your-PAT-with-read:packages>"
```

### 2. Echo credentials (all other dependencies)

Set the Echo access key as an environment variable. Ask your team lead or the release owners for the key.

```bash
export ECHO_LIBRARIES_ACCESS_KEY=<echo-access-key>
```

```powershell
$env:ECHO_LIBRARIES_ACCESS_KEY = "<echo-access-key>"
```

To make it permanent on Windows, use `setx ECHO_LIBRARIES_ACCESS_KEY "<echo-access-key>"` and restart the terminal and IntelliJ.

### 3. Using IntelliJ IDEA

IntelliJ starts Gradle itself, so the environment variables above must be visible to the IDE.

- Start IntelliJ from a terminal where the variables are set, or set them at user level (`setx`) and restart the IDE.
- After changing credentials, run **Gradle -> Reload All Gradle Projects**.

### 4. Verify the setup

```bash
# Resolves the wrapper from GitHub Packages and the rest from Echo
./gradlew :plugin-checkmarx-ast:dependencies --configuration compileClasspath --refresh-dependencies

# Full build of both plugins
./gradlew buildPlugin
```

Output ZIPs:

- `plugin-checkmarx-ast/build/distributions/checkmarx-ast-plugin.zip`
- `plugin-checkmarx-devassist/build/distributions/checkmarx-developer-assist-plugin.zip`

### Overriding the wrapper version

The default version is `defaultJavaWrapperVersion` in `gradle.properties`. To try another published version locally
without editing the file:

```bash
JAVA_WRAPPER_VERSION=2.4.36 ./gradlew buildPlugin
```

### Troubleshooting

| Symptom | Likely cause / fix |
|---------|-------------------|
| `Could not resolve com.checkmarx.ast:ast-cli-java-wrapper` with `401 Unauthorized` | `GITHUB_ACTOR` / `GITHUB_TOKEN` missing, expired, or the PAT lacks `read:packages`. |
| Same error with `403 Forbidden` | PAT is not SSO-authorized for the Checkmarx org, or your account cannot read the package. |
| `Could not resolve com.checkmarx.ast:ast-cli-java-wrapper` with `404 Not Found` | The requested version is not published to GitHub Packages. Check the version at <https://github.com/orgs/Checkmarx/packages>. |
| `401` on any other dependency (jackson, lombok, mockito, ...) | `ECHO_LIBRARIES_ACCESS_KEY` is missing or wrong. |
| Works in terminal but fails in IntelliJ | The IDE was started without the environment variables. Restart it from a configured shell, or set the variables at user level. |
| Stale failure after fixing credentials | Run with `--refresh-dependencies`, then reload the Gradle project in IntelliJ. |

### CI

GitHub Actions workflows authenticate automatically: `GITHUB_ACTOR` / `GITHUB_TOKEN` for GitHub Packages (jobs declare
`packages: read`) and the `ECHO_LIBRARIES_ACCESS_KEY` repository secret for Echo. No local-style setup is needed there.
For the token to read the wrapper package, this repository must have access to it under the package's
*Manage Actions access* settings.

Never commit tokens or keys. Keep them in environment variables.


## Contribution

We appreciate feedback and contribution to the JETBRAINS PLUGIN! Before you get started, please see the following:

- [Checkmarx contribution guidelines](docs/contributing.md)
- [Checkmarx Code of Conduct](docs/code_of_conduct.md)

<!-- LICENSE -->
## License
Distributed under the [Apache 2.0](LICENSE). See `LICENSE` for more information.


<!-- CONTACT -->
## Contact

Checkmarx - Checkmarx One Integrations Team

Project Link: [https://github.com/Checkmarx/ast-jetbrains-plugin](https://github.com/Checkmarx/ast-jetbrains-plugin)

Find more integrations from our team [here](https://github.com/Checkmarx/ci-cd-integrations#checkmarx-ast-integrations)


© 2025 Checkmarx Ltd. All Rights Reserved.

<!-- MARKDOWN LINKS & IMAGES -->
<!-- https://www.markdownguide.org/basic-syntax/#reference-style-links -->
[contributors-shield]: https://img.shields.io/github/contributors/Checkmarx/ast-jetbrains-plugin.svg
[contributors-url]: https://github.com/Checkmarx/ast-jetbrains-plugin/graphs/contributors
[forks-shield]: https://img.shields.io/github/forks/Checkmarx/ast-jetbrains-plugin.svg
[forks-url]: https://github.com/Checkmarx/ast-jetbrains-plugin/network/members
[stars-shield]: https://img.shields.io/github/stars/Checkmarx/ast-jetbrains-plugin.svg
[stars-url]: https://github.com/Checkmarx/ast-jetbrains-plugin/stargazers
[issues-shield]: https://img.shields.io/github/issues/Checkmarx/ast-jetbrains-plugin.svg
[issues-url]: https://github.com/Checkmarx/ast-jetbrains-plugin/issues
[license-shield]: https://img.shields.io/github/license/Checkmarx/ast-jetbrains-plugin.svg
[license-url]: https://github.com/Checkmarx/ast-jetbrains-plugin/blob/main/LICENSE
[install-shield]: https://img.shields.io/jetbrains/plugin/d/17672-checkmarx-ast
[install-url]: https://plugins.jetbrains.com/plugin/17672-checkmarx-ast