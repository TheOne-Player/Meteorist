<div align="center">

# Meteorist-One

**A continuation of the archived [Zgoly/Meteorist](https://github.com/Zgoly/Meteorist) project.**

Free and open-source add-on for [Meteor Client](https://meteorclient.com), packed with utilities for everyday gameplay and updated for newer Minecraft versions.

[![License][shield-repo-license]][repo-license]
[![Fabric][shield-fabric]][fabric]

</div>

> [!NOTE]
> **Meteorist-One** is a fork/continuation of the archived [Meteorist](https://github.com/Zgoly/Meteorist) repository originally created by Zgoly.

## 📑 Table of Contents

- [About](#about)
- [Changes from Upstream](#changes-from-upstream)
- [Requirements](#requirements)
- [Installation](#installation)
- [Building from Source](#building-from-source)
- [License](#license)

<a id="about"></a>

## 📖 About

Meteorist-One continues development of Meteorist, providing modules, commands, and HUD elements for [Meteor Client](https://meteorclient.com).

<a id="changes-from-upstream"></a>

## ✨ Changes from Upstream

### ZKillaura (`26.3`)
- **`sprint-reset`** *(off by default)*: Stops sprinting just before a falling attack and re-engages it right after if moving forward (`W`), guaranteeing critical hits.
- **`respect-offhand-use`** *(on by default)*: Pauses attacking while actively using an item in the offhand (e.g. eating a golden apple).
- **`allow-offhand-shield`** *(on by default, when `respect-offhand-use` is enabled)*: Toggleable exclusion for offhand shields that briefly drops the shield, lands the attack immediately, and re-engages the shield right after.
- **`prevent-cobweb-hits`** *(on by default)*: Prevents attacking targets through cobwebs.

### ZAimbot & ZAimTrainer (`26.3`)
- **`ZAimTrainer` *(separate module)***: Dedicated passive long-horizon training module that never moves your aim (and automatically pauses `ZAimbot` while active). Learns your aiming curve (6 angular error bins), vertical hitbox preference, movement lead factor, and residual variance directly from gameplay.
- **Live Visual Indicators in `ZAimTrainer`**:
  - **3D target box** color-coded by live alignment error (green `<=2.5°`, yellow `<=5°`, red `>5°`) + **3D aim-point marker** at the learned hitbox height.
  - **2D HUD overlay** showing recording status, live yaw/pitch/combined alignment error, target distance, attack cooldown timing, fall crit readiness (synced with `ZKillaura`), session duration/samples, checkpoint progress, and live metrics.
- **`ZAimbot` `aim-mode`** (`Standard` / `Trained`, default `Standard`): Aims using manual settings or the model trained by `ZAimTrainer` (persisted automatically in NBT).
- **Live Performance Metrics** (in both `ZAimbot` and `ZAimTrainer` GUIs): Sample count, active duration, coverage confidence, player yaw/pitch/combined MAE & RMSE, tracking accuracy (`<=2.5°` / `<=5°`), model directional fidelity, delta MAE/RMSE, per-bin response gains, and long-horizon checkpoint trends.
- **`fall-crit-boost`** *(on by default)*: Aligns aim more aggressively while falling when `ZKillaura` is using `on-fall` (with configurable `require-zkillaura-on-fall`, `fall-align-multiplier`, and `fall-snap-threshold`), clamping steps to prevent overshoot so critical hits land reliably.

<a id="requirements"></a>

## 📦 Requirements

### Required

- **[Java](https://adoptium.net/temurin/releases)**: 25 or higher
- **[Fabric Loader](https://fabricmc.net/use/installer/)**
- **[Meteor Client](https://meteorclient.com/)**

### Optional

- **[Baritone](https://meteorclient.com/api/downloadBaritone)** - required for **ItemSucker** module (pathfinding to items and returning to origin)
- **[Minescript](https://minescript.net/downloads)** - required for **Minescript Integration** module (custom script execution)

<a id="installation"></a>

## 📥 Installation

1. Install [Fabric Loader](https://fabricmc.net/use/installer/) for your Minecraft version.
2. Install [Meteor Client](https://meteorclient.com/) into your `mods` folder.
3. Build or download the Meteorist-One JAR (`meteorist-one-<version>.jar`) and drop it into your `.minecraft/mods` folder.
4. Launch Minecraft using the Fabric profile.

<a id="building-from-source"></a>

## 🛠️ Building from Source

### Prerequisites

- **[JDK](https://adoptium.net/temurin/releases)**: 25 or higher
- **[Git](https://git-scm.com/install/)**

### Steps

```bash
# Clone the repository
git clone https://github.com/TheOne-Player/Meteorist.git
cd Meteorist

# Build with Gradle (Linux/macOS)
./gradlew build

# Build with Gradle (Windows)
gradlew.bat build
```

The compiled JAR will be in `build/libs/`.

### Development Commands

```bash
# Run in development environment
./gradlew runClient

# Generate module/command/HUD element info JSON
./gradlew generateMeteoristInfo

# Clean build artifacts
./gradlew clean
```

<a id="license"></a>

## 📄 License

This project is licensed under the [GNU General Public License v3.0][repo-license].

Original project by [Zgoly](https://github.com/Zgoly/Meteorist). Continued as **Meteorist-One** by [TheOne-Player](https://github.com/TheOne-Player/Meteorist).

[shield-repo-license]: https://img.shields.io/github/license/TheOne-Player/Meteorist?style=flat&labelColor=001932&color=001932
[repo-license]: https://github.com/TheOne-Player/Meteorist/blob/main/LICENSE

[shield-fabric]: https://raw.githubusercontent.com/intergrav/devins-badges/v3/assets/cozy/supported/fabric_vector.svg
[fabric]: https://fabricmc.net/
