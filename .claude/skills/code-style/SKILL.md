# Правила кода: один класс на файл

**Правило:** каждый Kotlin-класс/интерфейс/объект/enum/sealed class живёт в отдельном файле.

**Имя файла** совпадает с именем основного класса: `MonitorViewModel.kt` → `class MonitorViewModel`.

**Исключения (разрешено в одном файле):**
- Приватные вспомогательные функции, используемые только одним классом
- Маленькие `data class` / `enum` / `sealed interface`, являющиеся неотъемлемой частью основного класса (например, `sealed interface MonitorState` для `MonitorViewModel`) — **но только если они используются только этим классом**
- `companion object` внутри основного класса

**Запрещено:**
- Два публичных класса в одном файле
- ViewModel + State в одном файле (state выносится в отдельный файл)
- Несколько несвязанных классов

**Пример правильно:**
```
MonitorState.kt      → sealed interface MonitorState
MonitorViewModel.kt  → class MonitorViewModel
MonitorScreen.kt     → @Composable fun MonitorScreen
```

**Пример неправильно:**
```
MonitorViewModel.kt  → sealed interface MonitorState + class MonitorViewModel  ← НЕТ
```
