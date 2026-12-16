# ZombieBuddy signing

Falling Leaves is signed with the **same author key** as Floppy Fabrics (DECISIONS D17). The full procedure, key
location, public key and the one-time Steam profile / authors-registry steps are in
`D:\Floppy-Fabrics\docs\ZOMBIEBUDDY_SIGNING.md`; nothing extra is needed for this mod.

- `pz-adapter/build.gradle` applies `io.github.zed-0xff.zb-gradle-plugin` 1.0.3; `assembleMod` depends on `signJarZBS`
  and ships `FallingLeaves.jar.zbs` next to `FallingLeaves.jar` (`42/media/java/client/`).
- Per machine, in the git-ignored `gradle.properties`: `zbsSteamID64` and `zbsPrivateKeyFile` (template:
  `gradle.properties.example`). Without them the jar is built unsigned and `assembleMod` warns.
- For Workshop installs the signer must also be the Workshop uploader (same account as Floppy Fabrics).
- The private key never goes into the repo or the mod folder.
