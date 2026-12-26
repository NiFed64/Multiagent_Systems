# Мультиагентные системы на JADE

Учебный проект из трёх независимых подпроектов на **Java + JADE 4.6.0**:

| Подпроект | Тема | Задания | Порт платформы |
|---|---|---|---|
| `Tsk1` | Децентрализованное вычисление суммы: координаторы, вычислители, заказчик | 1а – 1и | **1099** |
| `Tsk2` | Одноранговая маршрутизация в неориентированном графе | 2а – 2в | **1098** |
| `Coursework` | Локальный рынок электроэнергии микрорайона (двойной аукцион) | курсовая | **1100** |

Все три подпроекта запускаются одинаково: **главный контейнер с RMA** → **периферийный контейнер с агентами**. Команды вводятся во втором терминале.

---

## Содержание

- [Требования](#требования)
- [Структура проекта](#структура-проекта)
- [Настройка VS Code](#настройка-vs-code)
- [Tsk1 — вычисление суммы (1а–1и)](#tsk1--вычисление-суммы-1а1и)
- [Tsk2 — маршрутизация в графе (2а–2в)](#tsk2--маршрутизация-в-графе-2а2в)
- [Coursework — локальный рынок электроэнергии](#coursework--локальный-рынок-электроэнергии)
- [Порты и одновременный запуск](#порты-и-одновременный-запуск)
- [Соответствие заданиям](#соответствие-заданиям)

---

## Требования

- **JDK 17+** (работает и на 11)
- **JADE 4.6.0** — jar-файлы в папке `lib/`
  (`jade.jar`, `jadeTools.jar`, `http.jar`, `iiop.jar`, `commons-codec-*.jar`)
- **VS Code** + расширение *Extension Pack for Java* (или любая IDE / просто терминал)
- Windows, macOS или Linux

---

## Структура проекта

```
Lab1/
├── .vscode/
│   ├── settings.json          # sourcePaths + referencedLibraries
│   ├── tasks.json             # сборка и запуск
│   └── launch.json            # конфигурации отладки
├── lib/                       # jar-файлы JADE
│
├── Tsk1/src/
│   ├── MainContainerTsk1.java     # главный контейнер + создание агентов (1и)
│   ├── AgentContainerTsk1.java    # контейнер-приёмник Container-1
│   └── agents/
│       ├── CalculatorAgent.java       # вычислитель + Contract Net Responder
│       ├── CoordinatorAgent.java      # координатор + Contract Net Initiator
│       ├── CustomerAgent.java         # заказчик-диспетчер
│       ├── ClientAgent.java           # консоль управления
│       ├── ElectionBehaviour.java     # выборы координаторов (1ж)
│       ├── MigrationBehaviour.java    # миграция в агентный контейнер (1и)
│       ├── MigratableAgent.java       # интерфейс пост-миграционной инициализации
│       └── LogUtil.java               # логирование
│
├── Tsk2/src/
│   ├── MainContainerTsk2.java     # главный контейнер
│   ├── AgentContainerTsk2.java    # GraphContainer-1 + узлы графа
│   └── agents/
│       ├── GraphNodeAgent.java        # узел графа
│       └── GraphClientAgent.java      # консоль маршрутизации
│
├── Coursework/
│   ├── scenarios/                 # текстовые сценарии экспериментов
│   │   ├── S1_baseline.txt
│   │   ├── S2_no_batteries.txt
│   │   ├── S3_feeder_limit.txt
│   │   ├── S4_island.txt
│   │   ├── S5_market_kill.txt
│   │   └── S6_silent_death.txt
│   ├── results/                   # создаётся при первом прогоне
│   │   ├── <сценарий>-<timestamp>.log
│   │   └── summary.csv
│   └── src/
│       ├── MainContainerCW.java       # главный контейнер
│       ├── AgentContainerCW.java      # CW-Container + все агенты
│       └── cw/
│           ├── agents/
│           │   ├── MarketAgent.java              # рынок: двойной аукцион
│           │   ├── ProsumerAgent.java            # участник: генерация, батарея, заявка
│           │   ├── GridAgent.java                # внешняя сеть: тариф, лимит, остров
│           │   ├── ForecastAgent.java            # прогноз цены и генерации (EMA)
│           │   ├── MetricsAgent.java             # метрики и итоговые таблицы
│           │   ├── ClientAgent.java              # консоль управления
│           │   ├── ScenarioAgent.java            # исполнитель сценариев
│           │   └── MarketElectionBehaviour.java  # перевыборы рынка
│           ├── model/
│           │   ├── Order.java              # заявка BUY/SELL
│           │   ├── TradeResult.java        # персональный результат клиринга
│           │   ├── ClearingResult.java     # итог раунда
│           │   ├── MarketClearing.java     # алгоритм двойного аукциона
│           │   ├── Battery.java            # модель накопителя
│           │   └── Profiles.java           # суточные профили и тарифы
│           └── util/
│               ├── Proto.java              # языки ACL, типы DF, имена агентов
│               ├── Discovery.java          # обёртки над DF
│               ├── Log.java                # логирование
│               ├── Num.java                # форматирование чисел
│               └── Results.java            # запись прогонов в файлы
│
├── .gitignore
└── README.md
```

---

## Настройка VS Code

### `.vscode/settings.json`

```json
{
    "java.project.sourcePaths": [
        "Tsk1/src",
        "Tsk2/src",
        "Coursework/src"
    ],
    "java.project.referencedLibraries": [
        "lib/**/*.jar"
    ]
}
```

После изменения: `Ctrl+Shift+P` → **Java: Clean Java Language Server Workspace** → Restart.

### `.vscode/tasks.json`

```json
{
  "version": "2.0.0",
  "tasks": [
    {
      "label": "Build: all",
      "type": "shell",
      "command": "javac",
      "args": [
        "-encoding", "UTF-8", "-cp", "lib/*", "-d", "out",
        "-sourcepath", "Tsk1/src",
        "Tsk1/src/MainContainerTsk1.java", "Tsk1/src/AgentContainerTsk1.java"
      ],
      "problemMatcher": []
    },
    {
      "label": "Tsk1: main",
      "type": "shell",
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "out;lib/*", "MainContainerTsk1"],
      "problemMatcher": [],
      "presentation": { "panel": "dedicated", "group": "tsk1" }
    },
    {
      "label": "Tsk1: agents",
      "type": "shell",
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "out;lib/*", "AgentContainerTsk1"],
      "problemMatcher": [],
      "presentation": { "panel": "dedicated", "group": "tsk1", "focus": true }
    },
    {
      "label": "CW: main",
      "type": "shell",
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "out;lib/*", "MainContainerCW"],
      "problemMatcher": [],
      "presentation": { "panel": "dedicated", "group": "cw" }
    },
    {
      "label": "CW: agents",
      "type": "shell",
      "command": "java",
      "args": ["-Dfile.encoding=UTF-8", "-cp", "out;lib/*", "AgentContainerCW"],
      "problemMatcher": [],
      "presentation": { "panel": "dedicated", "group": "cw", "focus": true }
    }
  ]
}
```

---

## Tsk1 — вычисление суммы (1а–1и)

### Архитектура

```
Main-Container (AMS + DF + RMA)          Container-1
├── calc1  ─┐                            ├── calc1  ─┐
├── calc2   │ рождаются здесь,           ├── calc2   │ мигрировали сюда
├── calc3   │ затем мигрируют ──────────►├── calc3   │
├── client  │                            ├── client  │
└── customer┘                            ├── customer┘
                                         ├── coord-calcX  ← создаются выборами
                                         └── coord-calcY
```

Координаторы **не задаются вручную** — их выбирают вычислители (`ElectionBehaviour`, случайный приоритет, пул из 2 победителей). Каждый победитель создаёт `CoordinatorAgent`, который регистрируется в DF.

### Запуск

**Терминал 1:**
```powershell
java -cp "out;lib/*" MainContainerTsk1
```
Откроется RMA. Агенты рождаются в `Main-Container` и ждут появления `Container-1`.

**Терминал 2:**
```powershell
java -cp "out;lib/*" AgentContainerTsk1
```
Как только контейнер присоединится, агенты мигрируют, зарегистрируются в DF и проведут выборы.

**Все команды вводятся в терминале 2** — там живёт `ClientAgent`.

### Вывод консоли

```
[SYS] CALC1: Born in MAIN container. Will migrate to CONTAINER-1.
[NET] CALC1: MIGRATION start. Target container = CONTAINER-1 ...
[SYS] CALC1: MIGRATION SUCCESS: now in CONTAINER-1 after N attempt(s).
[SYS] CALC1: Post-migration setup on CONTAINER-1.
[NET] CALC1: ELECTION START priority=... desiredCoordinators=2 peers=[CALC2, CALC3]
[CN] CALC3: ELECTION won. Spawned coordinator COORD-CALC3
[SYS] COORD-CALC3: Started. Registered in DF as Contract Net Initiator.
```

### Команды консоли

| Команда | Режим | Действие |
|---|---|---|
| `1` | MONITOR | перейти в CLIENT MODE (скрыть системные логи) |
| `2` | CLIENT | вернуться в MONITOR MODE |
| `A,B` (например `1,30`) | CLIENT | вычислить сумму от A до B |
| `test-refuse` | любой | два быстрых запроса на одного координатора → демонstration REFUSE |
| `test-parallel` | любой | задачи разным координаторам → параллельная работа |
| `kill <coordName>` | любой | kill-switch координатора → перевыборы |
| `exit` | CLIENT | завершить агента-клиента |

### Сценарии проверки

**Базовое вычисление (1а–1д):**
```
1
1,30
```
Ожидается `✅ RESULT: Final sum = 465`.

В логах виден Contract Net:
```
[CN] COORD-CALC1: TASK START ... subtasks=3 responders=3
[CN] COORD-CALC1: CFP SENT ...
[CN] COORD-CALC1: AWARDS ... p0->CALC1(4); p1->CALC2(3); p2->CALC3(3)
[CN] COORD-CALC1: INFORM ... total=55 pending=0
[CN] COORD-CALC1: TASK END ... sum=55
```

**REFUSE (1в):**
```
test-refuse
```
Ожидается `❌ RESULT: Coordinator is busy...`, затем `✅ RESULT: Final sum = 55`.

**Параллельность (1г):**
```
test-parallel
```
Задачи уходят разным координаторам, вычислители считают в отдельных потоках.

**Kill-switch и перевыборы (1з):**
```
kill coord-calc1
```
Ожидается: дерегистрация из DF → `MARKET_DIED`/heartbeat-таймаут → перевыборы → новый координатор → работоспособность заказчика.

### Подробные логи

По умолчанию `LogUtil.verbose = false`. Чтобы включить, добавьте в `MainContainerTsk1.main()` перед созданием агентов:
```java
agents.LogUtil.verbose = true;
```

---

## Tsk2 — маршрутизация в графе (2а–2в)

### Топология (циклический граф)

```
NodeA ↔ NodeB
  ↕        ↕
NodeD ↔ NodeC
```

Каждый узел знает **только своих соседей** (передаются аргументами). Маршрут ищется рассылкой по соседям с накоплением пути.

Защита от зацикливания:
- `pathSoFar` — узел не отправляет запрос туда, где уже был;
- `seenSearchIds` — повторный приход того же поиска отклоняется;
- `MAX_HOPS = 8` — жёсткий лимит длины пути.

### Запуск

**Терминал 1:**
```powershell
java -cp "out;lib/*" MainContainerTsk2
```

**Терминал 2:**
```powershell
java -cp "out;lib/*" AgentContainerTsk2
```

В RMA появится `GraphContainer-1` с узлами `NodeA…NodeD` и `GraphClient`.

### Команды консоли (терминал 2)

| Команда | Действие |
|---|---|
| `ROUTE <Target> <Start>` | найти маршрут, например `ROUTE NodeC NodeA` |
| `test-cycle` | автотест: два маршрута + поиск несуществующего узла |
| `exit` | завершить клиента |

---

## Coursework — локальный рынок электроэнергии

### Тема

**«Мультиагентная система децентрализованной торговли электроэнергией в микрорайоне с распределённой генерацией и накопителями»**

Микрорайон из 6 участников торгует энергией через **двойной аукцион с единой ценой клиринга**. Непокрытый остаток закрывается внешней сетью. Цена клиринга никем не задаётся — она возникает из соотношения заявок и меняется по часам суток.

### Агенты

| Агент | Кол-во | Роль | DF-тип |
|---|---|---|---|
| `MarketAgent` | 1 | организатор аукциона, источник тактов | `energy-market` |
| `ProsumerAgent` | 6 | приватный профиль, батарея, заявка | `energy-prosumer` |
| `GridAgent` | 1 | тариф, feed-in, лимит фидера, остров | `energy-grid` |
| `ForecastAgent` | 1 | прогноз цены и генерации (EMA) | `energy-forecast` |
| `MetricsAgent` | 1 | сбор отчётов, итоговые таблицы | `energy-metrics` |
| `ClientAgent` | 1 | консоль управления | — |

Участники:

| Агент | Профиль | Нагрузка | Генерация | Батарея |
|---|---|---|---|---|
| `house1` | солнечная | 1.6 кВт | 5.0 кВт | 10 кВт·ч / 3 кВт |
| `house2` | солнечная | 1.4 кВт | 4.0 кВт | 8 / 2.5 |
| `house3` | только нагрузка | 1.8 кВт | — | 6 / 2 |
| `house4` | только нагрузка | 1.5 кВт | — | — |
| `wind1` | ветровая | 0.6 кВт | 3.5 кВт | — |
| `shop1` | коммерческая | 4.0 кВт | — | 5 / 2 |

### Модель

- **Такт** = 1 час модельных суток, всего 24 такта.
- **Тариф сети**: пик 9.00 (7–9, 18–21), день 6.00 (10–17), ночь 3.00.
- **Feed-in** (приём избытка сетью): 2.00.
- **Лимит фидера**: 25 кВт.
- **Клиринг**: заявки сортируются, находится предельная торгуемая пара, `Q* = min(спрос, предложение)`, `p* = (bid + ask) / 2`, объём распределяется пропорционально с «водопадом».
- **Стратегия батареи**: заряд в дешёвые часы, разряд в дорогие; порог определяется прогнозом цены.

### Протокол раунда

```
Market    --CFP(t, tariff, feedIn)-->  Prosumers
Prosumer  --PROPOSE(side;qty;price)--> Market   (или REFUSE)
Market    [окно сбора] → клиринг
Market    --INFORM(traded, p*, residual)--> Prosumers
Prosumer  --REQUEST(RESIDUAL)--> Grid
Grid      --INFORM(delivered, money)--> Prosumer
Prosumer  --INFORM(REPORT)--> Metrics
Market    --INFORM(ROUND)--> Metrics + Forecast
```

### Запуск

**Терминал 1:**
```powershell
java -cp "out;lib/*" MainContainerCW
```

**Терминал 2:**
```powershell
java -cp "out;lib/*" AgentContainerCW
```

### Параметры запуска агентного контейнера

| Свойство | По умолчанию | Смысл |
|---|---|---|
| `-Dcw.batteries=off` | `on` | отключить все накопители (для S2) |
| `-Dcw.tickms=1200` | 1200 | длительность такта, мс |
| `-Dcw.ticks=24` | 24 | число тактов |
| `-Dcw.cap=25` | 25 | лимит фидера, кВт |
| `-Dcw.port=1100` | 1100 | порт платформы |

Пример:
```powershell
java -Dcw.batteries=off -Dcw.tickms=2000 -cp "out;lib/*" AgentContainerCW
```

### Команды консоли (терминал 2)

| Команда | Действие |
|---|---|
| `help` | список команд |
| `start` | запустить сутки |
| `pause` / `resume` | остановить / продолжить часы |
| `reset` | полный сброс: рынок, сеть, метрики, батареи |
| `speed <ms>` | длительность такта |
| `status` | состояние рынка и сети |
| `metrics` | печать отчёта метрик |
| `island on\|off` | обрыв / восстановление фидера |
| `cap <kW>` | лимит фидера |
| `kill market [silent]` | kill-switch рынка → перевыборы |
| `scenario list` | список сценариев |
| `scenario <n\|имя>` | прогнать один сценарий |
| `scenario all` | прогнать все сценарии подряд |
| `scenario stop` | очистить очередь |
| `record [label]` / `record off` | запись вывода в файл |
| `verbose` | подробные логи `[DBG]` вкл/выкл |
| `monitor` | системные логи вкл/выкл |
| `exit` | завершить агента-клиента |

### Сценарии экспериментов

Перед каждым сценарием выполняется полный сброс, поэтому метрики не смешиваются.

| Файл | Что проверяет |
|---|---|
| `S1_baseline.txt` | полная система: рынок + накопители |
| `S2_no_batteries.txt` | тот же рынок без накопителей (нужен `-Dcw.batteries=off`) |
| `S3_feeder_limit.txt` | сужение фидера до 6 кВт в вечерний пик → нормирование |
| `S4_island.txt` | островной режим: импорт = 0, разряд батарей, рост цены |
| `S5_market_kill.txt` | управляемая гибель рынка → перевыборы |
| `S6_silent_death.txt` | тихая гибель → срабатывает watchdog по таймауту CFP |

Запуск:
```
scenario list
scenario 4
```
или все подряд:
```
scenario all
```

**S2 требует другой конфигурации агентов.** Перезапустите агентный контейнер с флагом и выполните первый сценарий:
```powershell
java -Dcw.batteries=off -cp "out;lib/*" AgentContainerCW
```
```
scenario 1
```

### Результаты

Пишутся автоматически в `Coursework/results/`:

```
Coursework/results/
├── S1_baseline-20261118-214012.log     # полный вывод прогона
├── S4_island-20261118-214233.log
└── summary.csv                          # одна строка на прогон
```

`summary.csv` (разделитель `;`, открывается в Excel):
```
timestamp;run;ticks;gen;demand;localBuy;localSell;gridImport;gridExport;turnover;avgPrice;cost;baseline;savingPct;ssrPct;unserved
```

### Метрики

```
Cost_actual   = локальная покупка·p* + импорт·tariff − локальная продажа·p* − экспорт·feedIn
Cost_baseline = дефицит·tariff − избыток·feedIn        (без рынка и батарей, считается в том же прогоне)
Saving %      = (baseline − actual) / baseline · 100
SSR %         = (Σ min(gen, demand) + Σ localBuy) / Σ demand · 100
Unserved      = непокрытая нагрузка, кВт·ч
```

Итоговая таблица печатается автоматически по завершении суток и по команде `metrics`.

---

## Порты и одновременный запуск

| Подпроект | Порт |
|---|---|
| Tsk1 | 1099 |
| Tsk2 | 1098 |
| Coursework | 1100 |

Порты разные, поэтому **все три платформы можно держать одновременно**. Но внутри одного подпроекта может быть только **один** главный контейнер — иначе `Address already in use`.

Перед повторным запуском закройте оба терминала предыдущего сеанса (`Ctrl+C`).

---

## Соответствие заданиям

### Tsk1

| Задание | Реализация |
|---|---|
| **1а** | `REQUEST`/`CONFIRM` на языке `sum`, координатор делит диапазон между вычислителями |
| **1б** | Обнаружение вычислителей через DF (`sum-calculation`), поиск при поступлении задачи |
| **1в** | FSM `WAITING → BUSY → WAITING` у координатора, `REFUSE` во время вычисления (`test-refuse`) |
| **1г** | `OneShotBehaviour` + `ThreadedBehaviourFactory`; несколько координаторов, заказчик как третий вид агента (`test-parallel`) |
| **1д** | Contract Net: `CFP → PROPOSE → ACCEPT_PROPOSAL / REJECT_PROPOSAL → INFORM`, единая цена, load balancing |
| **1е** | Главный и периферийный контейнеры в разных процессах |
| **1ж** | `ElectionBehaviour` — отдельное поведение выборов, случайный приоритет, пул из 2 координаторов, регистрация в DF |
| **1з** | Дерегистрация из DF, kill-switch, heartbeat + watchdog, перевыборы, очередь заказчика |
| **1и** | Агенты рождаются в `Main-Container` и мигрируют в `Container-1` через `doMove()`; `MigrationBehaviour` — FSM со слабой миграцией |

### Tsk2

| Задание | Реализация |
|---|---|
| **2а** | Одноранговый граф, соседи через аргументы, `ROUTE` → `CONFIRM` со списком имён или `DISCONFIRM` |
| **2б** | Главный и периферийный контейнеры (`GraphContainer-1`) |
| **2в** | Кольцевая топология; `pathSoFar`, `seenSearchIds`, `MAX_HOPS`; автотест `test-cycle` |

### Coursework

Двойной аукцион, накопители с прогнозной стратегией, отказоустойчивость (островной режим, гибель рынка + перевыборы), измеримые метрики, автоматизированные сценарии с сохранением результатов.

---

## `.gitignore`

```gitignore
# JADE runtime artifacts
APDescription.txt
MTPs-*.txt

# build output
out/
bin/

# experiment logs
results/
Coursework/results/
```
