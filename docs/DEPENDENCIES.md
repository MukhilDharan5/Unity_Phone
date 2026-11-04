# Dependencies and license inventory

No license has been assigned to Unity Phone's original source. The reference checkout is excluded from the build and delivery. The project's original vector phone artwork and Compose layouts were authored here; there are no imported Fossify assets.

Direct production dependencies:

| Component | Selected version | License |
| --- | --- | --- |
| Kotlin compiler / standard library | 2.4.21 (explicit compiler selection with AGP built-in Kotlin) | Apache-2.0 |
| Compose BOM | 2026.09.00 | Apache-2.0 |
| Compose UI, Foundation, Material 3 | BOM-managed | Apache-2.0 |
| AndroidX Activity Compose | 1.13.0 | Apache-2.0 |
| AndroidX Lifecycle Compose / ViewModel | 2.11.0 | Apache-2.0 |
| AndroidX DataStore preferences | 1.3.0 | Apache-2.0 |
| Kotlin coroutines Android | 1.11.0 | Apache-2.0 |
| Local `ipc` module | project source | Not assigned |

Build/development/test dependencies include Gradle 9.6.0 (Apache-2.0), Android Gradle Plugin 9.4.0 (Apache-2.0), Compose compiler plugin 2.4.21 (Apache-2.0), JUnit 4.13.2 (EPL-1.0), Robolectric 4.17 (MIT), AndroidX Test 1.3.0/1.7.0 (Apache-2.0), and Compose test modules (Apache-2.0). They are not shipped in the application runtime. Android SDK/JDK tooling remains subject to its vendor distribution terms; the SDK is not redistributed here. Standard system `org.json` is supplied by Android. The authentication test fixture contains only the companion's public certificate, never a private key.

`gradlew.bat :app:dependencyInventory` writes the resolved debug runtime coordinates to `runtime-dependencies.txt`. `tools/Inventory-Licenses.ps1` reads cached upstream Maven POM license metadata into `runtime-licenses.csv`. That file includes transitive libraries and debug tooling and marks unavailable metadata for review. Check the resolved files rather than assuming the direct table exhausts the package graph.

For distribution, retain required third-party notices/license texts, review the runtime inventory for the chosen release variant, and select a license for original source explicitly. This record does not assign a license to the application or make a legal conclusion about independent licensing.
