# CurseForge dependencies

Our project: MCA AI Expansion, ID 1848069. Checked 2026-12-14.

The upload form does not save relations: only the project default (MCA Reborn) survived on every 1.5.0 and 1.5.1 file,
even for mods added by hand on the form. So upload first, then open the file's edit page and add them there.
In "Add related project", search by the ID, not the name (there are many look-alikes). If the search keeps saying
"No options", reload the page. Then check the public list (it lags a few minutes):
`https://www.curseforge.com/api/v1/mods/1848069/files/<file id>/dependencies?index=0&pageSize=50`

| Mod | ID | Type | NeoForge 1.21.1 | Forge 1.20.1 | Fabric 1.21.1 | Fabric 1.20.1 |
|---|---|---|---|---|---|---|
| MCA Reborn | 535291 | Required (project default) | yes | yes | yes | yes |
| Fabric API | 306612 | Required | - | - | yes | yes |
| Cloth Config API | 348521 | Optional | yes | yes | yes | yes |
| Immersive Melodies | 904471 | Optional | yes | yes | yes | yes |
| Mod Menu | 308702 | Optional | - | - | yes | yes |
| Create | 328085 | Optional | yes | yes | - | - |
| Create Fabric | 624165 | Optional | - | - | - | yes |
| Apotheosis | 313970 | Optional | yes | yes | - | - |
| Townstead | 1464195 | Optional | yes | yes | - | - |
| MCA Capitals | 1612028 | Optional | yes | yes | - | - |
| MCA Quests | 1579993 | Optional | yes | yes | - | - |
| MCA: Romantic Expansion | 1533463 | Optional | yes | yes | - | - |
| MCA Descendants | 1510862 | Optional | yes | yes | - | - |

Not Cloth API (317121): that is an old, different mod, listed by mistake up to 1.3.0.
Forge Config API Port is inside the Fabric jars, so it is not listed.

1.5.0 file IDs: NeoForge 10292927, Fabric 1.21.1 10292905, Fabric 1.20.1 10292872, Forge 1.20.1 10292795.
1.5.1 file IDs (only these two were uploaded): Fabric 1.20.1 10426595, Forge 1.20.1 10426563.
