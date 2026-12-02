# Protocolo de datos de Albion — referencia para la sección Datos

Documento de trabajo para llevar la sección **Datos** de Albion Trading a lo que hace
AFM Data Client. Todo lo que sigue está sacado del código **público** del proyecto
[AFMDataClientCore](https://github.com/JPCodeCraft/AFMDataClientCore) (C#), leído desde el
código publicado, no desde el APK.

> **Uso privado.** La licencia de ese proyecto prohíbe el uso comercial y cualquier
> distribución de pago; exige que todo derivado publicado siga siendo abierto, lleve la
> licencia y enlace al repositorio original. Aquí se usa como referencia de protocolo para
> una app personal que no se distribuye. Si algún día se publica, hay que cumplir esas tres
> condiciones o no publicar.

## 1. Cómo está partido AFM (y por qué importa)

El propio README del core lo dice:

> *"Shared protocol and upload implementation for the Avalonia desktop client and MAUI mobile
> client. [...] Sessions, encounters, party relationships, correlations, and database
> persistence belong to the host; the shared parser does not aggregate activity or infer
> rewards."*

Es decir, hay dos capas:

| Capa | Qué hace | ¿Público? |
|---|---|---|
| **Core** (`AFMDataClientCore`) | Decodifica Photon 18 y convierte cada evento/respuesta en un objeto con campos tipados | **Sí** |
| **Host** (desktop `AlbionDataAvalonia`) | Agrupa esos objetos en sesiones, calcula totales y los pinta | **Sí** |
| **Host móvil** (`AFMDataClientMaui`) | Lo mismo para Android | **No** (404: el repo no es público) |

Lo que hay que portar a Java es de las dos primeras capas. La tercera solo aporta la
disposición de la interfaz, que ya tenemos en la app del móvil para mirarla.

El APK instalado (`com.afm.dataclientmobile` 0.16.0) es .NET MAUI: 113 bibliotecas
`libaot-*.dll.so` con los ensamblados AOT y un `classes.dex` de 8,9 MB que es solo el
arranque de Mono. Sus ensamblados propios son `AFMDataClient.Core`, `AFMDataClientMaui` y
`Serilog` — o sea, el core que sí es público.

## 2. Inventario de paquetes

Nombres de archivo = eventos y respuestas que el core sabe interpretar.

- **69 eventos**: `UpdateFame`, `TakeSilver`, `PartySilverGained`, `HarvestFinished`,
  `Died`, `KilledPlayer`, `KnockedDown`, `NewLoot`, `OtherGrabbedLoot`, `NewMob`,
  `NewLootChest`, `LootChestOpened`, `UpdateLootChest`, `NewCharacter`, `NewBuilding`,
  `NewRandomDungeonExit`, `NewSimpleItem`, `NewEquipmentItem`, `InventoryPutItem`,
  `InventoryDeleteItem`, `InventoryState`, `HealthUpdate(s)`, `InCombatStateUpdate`,
  `Leave`, `MistsLandmark`, `PremiumChanged`, `Fame`/`Achievement*`, `Party*`,
  `FarmableObjectInfo`, `FarmBuildingInfo`, `BoostFarmable`, `CraftingFocusUpdate`,
  `FestivitiesUpdate`, `GoldPriceUpload`, `MarketUpload`…
- **20 respuestas**: `JoinResponse`, `AuctionGetOffers`, `AuctionGetRequests`,
  `AuctionGetItemAverageStats`, `AuctionGetGoldAverageStats`, `FarmingActionResponse`,
  `FishingFinishResponse`, `GetIslandInfos`, `ReadMail`, `ChangeCluster`, …

## 2.1 Códigos numéricos (de `EventCodes.cs` / `OperationCodes.cs`, públicos)

| Código | Evento | Para qué |
|---:|---|---|
| 1 | `Leave` | una entidad sale de tu vista; NO delimita sesión (§4.2) |
| 29 | `NewCharacter` | personaje y zona (**tu parser ya lo usa**) |
| 45 | `NewBuilding` | edificios de isla/granja |
| 61 | `HarvestFinished` | recolección |
| 62 | `TakeSilver` | plata |
| 82 | `UpdateFame` | fama |
| 98 | `NewLoot` | botín |
| 123 | `NewMob` | mobs |
| 152 | `AchievementProgressInfo` | progreso |
| 163 | `KilledPlayer` | kills |
| 164 | `Died` | muertes |
| 165 | `KnockedDown` | derribos |
| 230–237 | `Party*` | party |
| 266 | `RewardGranted` | recompensas |
| 277 | `InCombatStateUpdate` | en combate |
| 278 | `OtherGrabbedLoot` | botín de otros |
| 286 | `PremiumChanged` | premium |
| 291 | `JournalGotFull` | diario lleno |
| 392–394 | `NewLootChest` / `UpdateLootChest` / `LootChestOpened` | cofres |
| 465 | `EstimatedMarketValueUpdate` | valor estimado |

El enum completo tiene **711 códigos**; estos son los que usa la Actividad de AFM.

## 3. Claves de parámetro (verificadas leyendo los constructores)

Estas son las que alimentan las cifras que hoy están aparcadas:

### `UpdateFame` — fama
| Clave | Uso |
|---|---|
| 0 | object id del actor |
| 5, 8 | factores de bonus |
| 12 | fama extra comprada con *Quick Learn* (punto fijo) — **es fama de personaje**, se suma una vez |
| 13 | clave 12 × nº de nodos del destiny board acreditados (1 madera, 2 ciertas kills, 3 con escudo+lanza) |
| 14 | plata cobrada por ese bonus (punto fijo) |
| 17 | (usada por el parser) |

### `TakeSilver` — plata
| Campo | Escala |
|---|---|
| `GrossRaw` / `ClusterTaxRaw` / `GuildTaxRaw` / `AlliancePenaltyRaw` / `NetRaw` | **÷ 10000** |
| `TimeStamp` | clave 1 |

`SilverGained = NetRaw / 10000`. Los impuestos de zona, guild y alianza van por separado.

### `HarvestFinished` — recolección
| Clave | Uso |
|---|---|
| 0 | object id del jugador |
| 3 | object id del recurso |
| 4 | **item id** (el recurso recogido) |
| 5 | unidades estándar |
| 6 | bonus de recolección |
| 7 | bonus premium |
| 9 / 10 | drops extra: lista de ids y lista de cantidades (p. ej. `T4_SKILLBOOK_GATHER_WOOD`) |

`TotalQuantity` es la suma utilizable; si `ItemId` o la cantidad no son válidos, el evento no cuenta.

### `Died` — muertes
`VictimObjectId`, `VictimName`, `VictimGuild`, `KillerObjectId`, `KillerName`, `KillerGuild`,
y **clave 17 = muerte letal** (las muertes de arena la omiten: no son letales).

### `KilledPlayer` — kills
Claves 0..3 (actor y objetivo).

### `OtherGrabbedLoot` / `NewLoot` — botín
`ObjectId`, `SourceName`, y en `OtherGrabbedLoot` además `PlayerName`, `IsSilver`, `ItemId`,
`Amount`/`RawAmount`. Sirve para el botín que recoge otro (fiesta/party) y para marcar qué se
perdió.
