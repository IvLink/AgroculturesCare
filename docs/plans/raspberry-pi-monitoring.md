# План: Raspberry Pi + камера для непрерывного мониторинга

**Статус:** черновик плана. Начинать после завершения рефакторинга и R2-доставки моделей.
**Связано с:** [AI_Android_AgroAI_6_Month_Plan.md](../AI_Android_AgroAI_6_Month_Plan.md), [feature-flow-modularization.md](feature-flow-modularization.md)

---

## 1. Задача

Стационарный модуль на Raspberry Pi с камерой для непрерывного наблюдения за томатами. Отличается от телефонного сценария:

| | Телефон | Raspberry Pi |
|---|---|---|
| Ракурс | close-up листа | общий вид куста/грядки |
| Модель | классификатор (9 классов) | детектор (рамки + классы) |
| Режим | по запросу пользователя | непрерывно / по расписанию |
| Действие | RAG → Gemma на экране | уведомление на телефон |
| Питание | батарея | розетка 24/7 |

---

## 2. Оборудование: что купить

### Основное

| Компонент | Зачем | Примерная цена | Ссылка |
|---|---|---|---|
| **Raspberry Pi 5, 8 ГБ** | Основная плата. 8 ГБ — минимум для ONNX inference + видео | ~8 500 грн | [evo.net.ua](https://evo.net.ua/ru/mikrokompiuter-raspberry-pi-5-board-8gb/) |
| **Камера Module 3 Wide** | Широкоугольная камера для общего вида растений | ~2 500 грн | [evo.net.ua](https://evo.net.ua/ru/kamera-raspberry-pi-camera-module-3-wide/) |
| **FPC-шлейф 500 мм** | Соединяет камеру с платой (стандартный шлейф короткий) | ~200 грн | [evo.net.ua](https://evo.net.ua/ru/raspberry-pi-5-fpc-cables-camera-500mm/) |
| **БП 27W USB-C PD** | Официальный БП. Нужен именно PD 27W — обычный 5V не запустит Pi 5 | ~700 грн | [evo.net.ua](https://evo.net.ua/ru/raspberry-pi-5-27w-usb-c-pd-psu-eu-white/) |
| **Активный кулер** | Pi 5 греется при inference. Без кулера — троттлинг | ~450 грн | [evo.net.ua](https://evo.net.ua/ru/raspberry-pi-5-active-cooler/) |
| **Корпус** | Защита от пыли/влаги. С вентиляцией под кулер | ~500 грн | [evo.net.ua](https://evo.net.ua/ru/korpus-raspberry-pi-5-case-red-white/) |
| **MicroSD карта 64 ГБ+** | ОС + модели + логи. Нужна A2/V30 для скорости | ~400 грн | Любой магазин |

**Итого: ~13 000 грн**

### Что НЕ нужно покупать

| Компонент | Почему не нужен |
|---|---|
| **Raspberry Pi AI Camera** | Встроенный NPU — избыточность. ONNX на CPU Pi 5 достаточно. Камера в 3-4 раза дороже без выигрыша для MVP |
| Монитор/клавиатура | Настраивается через SSH по сети |
| Внешняя графическая карта | Не поддерживается |
| SSD | SD-карты достаточно для модели такого размера |

---

## 3. Почему Camera Module 3 Wide, а не AI Camera

| | Camera Module 3 Wide | AI Camera |
|---|---|---|
| Разрешение | 12 МП | 12 МП |
| Угол обзора | 120° (wide) | 78° (standard) |
| Нейросеть | Нет (CPU Pi) | Встроенный NPU |
| Цена | ~2 500 грн | ~8 000 грн |
| Сложность | Простая | Нужен отдельный SDK |
| Для MVP | **Достаточно** | Избыточно |

**Решение:** начинаем с Camera Module 3 Wide. Wide-угол нужен потому что камера смотрит на грядку с расстояния, а не на один лист.

---

## 4. Программный стек

```
┌─────────────────────────────────────────┐
│           Raspberry Pi 5                │
│                                         │
│  Camera Module 3 Wide                   │
│       ↓                                 │
│  libcamera / Picamera2                  │
│       ↓                                 │
│  Frame capture (расписание/событие)     │
│       ↓                                 │
│  Preprocess (resize, normalize)         │
│       ↓                                 │
│  YOLO Detection (ONNX Runtime)          │
│       ↓                                 │
│  Result: рамки + классы + confidence    │
│       ↓                                 │
│  Filter (confidence > threshold)        │
│       ↓                                 │
│  Local storage (SQLite + изображения)   │
│       ↓                                 │
│  HTTP server (FastAPI / Ktor)           │
│       ↓                                 │
│  Уведомление на Android (WebSocket/FCM) │
└─────────────────────────────────────────┘
```

### Компоненты

| Слой | Технология | Зачем |
|---|---|---|
| ОС | Raspberry Pi OS Lite (64-bit) | Без GUI — экономим ресурсы |
| Камера | Picamera2 (Python) или libcamera | Официальная библиотека для Camera Module 3 |
| Inference | ONNX Runtime (Python или C++) | Та же технология что на телефоне |
| Детектор | YOLOv8/v11 detection (ONNX) | Рамки + классы, не просто классификация |
| Хранение | SQLite + файловая система | Логи обнаружений + фото |
| API | FastAPI (Python) или Ktor (Kotlin) | REST + WebSocket для Android |
| Уведомления | WebSocket / Firebase | Push на телефон |
| Мониторинг | systemd service | Автозапуск, рестарт при падении |

---

## 5. Модель детекции

### Чем отличается от телефонной

| | Телефон (классификатор) | Raspberry Pi (детектор) |
|---|---|---|
| Вход | Один лист крупным планом | Общий вид куста/грядки |
| Выход | Вероятность класса | Рамки (x,y,w,h) + класс + вероятность |
| Модель | `tomato9_yolo26n_cls_int8_qdq.onnx` | Нужна detection-модель |
| Размер входа | 224×224 | 640×640 |

### Какую модель взять

1. **YOLOv8n / YOLO11n detection** — начальная модель. Обучить на собственных данных
2. **Предобученные веса** `yolov8n.pt` / `yolo11n.pt` — общие веса, fine-tune на томатах
3. **Экспорт в ONNX** — тот же пайплайн что для классификатора

### Что нужно для обучения

| Данные | Сколько | Откуда |
|---|---|---|
| Фото кустов с разного расстояния | 500-1000 | Собственные, с Pi камеры |
| Разметка рамок (bounding boxes) | На каждом фото | Roboflow / CVAT |
| Классы | healthy, late_blight, early_blight, ... | Те же 8 болезней |
| Валидация | 10-20% | Отдельные дни/места |

---

## 6. Настройка Raspberry Pi

### Шаг 1: Установка ОС

```bash
# Скачать Raspberry Pi Imager
# Выбрать: Raspberry Pi OS Lite (64-bit), Bookworm
# Настроить: WiFi, SSH, username/password
# Записать на SD-карту
```

### Шаг 2: Первый запуск

```bash
# Подключиться по SSH
ssh pi@raspberrypi.local

# Обновить
sudo apt update && sudo apt upgrade -y

# Установить Python и зависимости
sudo apt install -y python3-pip python3-venv libatlas-base-dev

# Камера
sudo apt install -y python3-picamera2

# ONNX Runtime
pip install onnxruntime numpy opencv-python-headless
```

### Шаг 3: Проверка камеры

```bash
# Тест камеры
libcamera-hello --timeout 5000

# Снять фото
libcamera-still -o test.jpg --width 1920 --height 1080
```

### Шаг 4: Развернуть модель

```bash
# Скачать модель с R2
wget https://pub-468f832052384377b93fc61afac2c978.r2.dev/pi/detection_model.onnx

# Или скопировать с телефона/компьютера
scp model.onnx pi@raspberrypi.local:~/models/
```

### Шаг 5: Запуск как сервис

```bash
# Создать systemd service
sudo nano /etc/systemd/system/agro-monitor.service

[Unit]
Description=AgroAI Plant Monitor
After=network.target

[Service]
Type=simple
User=pi
WorkingDirectory=/home/pi/agro-monitor
ExecStart=/home/pi/agro-monitor/venv/bin/python monitor.py
Restart=always
RestartSec=10

[Install]
WantedBy=multi-user.target

# Включить
sudo systemctl enable agro-monitor
sudo systemctl start agro-monitor
```

---

## 7. Связь с Android

### Вариант A: REST API + polling (простой)

```
Android → GET http://raspberrypi.local:8080/api/detections
← JSON: [{time, image, boxes, confidence}]
```

### Вариант B: WebSocket + push (лучше)

```
Android → WS ws://raspberrypi.local:8080/ws
← {event: "disease_detected", data: {...}}
```

### Вариант C: Firebase FCM (для уведомлений)

```
Pi → Firebase → Android notification
```

**Для MVP:** вариант A (REST) + сохранённые фото. Push-уведомления — позже.

---

## 8. Архитектура Android-приложения

```
androidApp
  └── SettingsScreen (настройка адреса Pi)
  └── MonitorScreen (лента обнаружений)
       └── DetectionCard (фото + рамки + класс + время)
  └── NotificationWorker (фоновая проверка новых обнаружений)
```

---

## 9. Пошаговый план реализации

### Фаза 0: Подготовка (1-2 дня)
- [ ] Заказать оборудование
- [ ] Установить Raspberry Pi OS
- [ ] Настроить SSH и сеть
- [ ] Проверить камеру

### Фаза 1: Baseline (3-5 дней)
- [ ] Запустить предобученный YOLOv8n на Pi
- [ ] Проверить скорость inference (нужно < 2 сек на кадр)
- [ ] Сделать скрипт захвата кадров по расписанию
- [ ] Сохранять результаты в SQLite

### Фаза 2: Собственные данные (2-4 недели)
- [ ] Снять 500+ фото кустов с Pi камеры
- [ ] Разметить рамки (Roboflow)
- [ ] Дообучить YOLOv8n на собственных данных
- [ ] Экспортировать в ONNX
- [ ] Проверить на Pi

### Фаза 3: Интеграция (1-2 недели)
- [ ] HTTP API на Pi (FastAPI)
- [ ] Экран мониторинга в Android
- [ ] Фоновая проверка новых обнаружений
- [ ] Уведомления (WebSocket/FCM)

### Фаза 4: MVP (1 неделя)
- [ ] Автозапуск при загрузке Pi
- [ ] Логи и мониторинг
- [ ] Тест в полевых условиях
- [ ] Документация

---

## 10. Риски и митигация

| Риск | Вероятность | Митигация |
|---|---|---|
| Pi 5 греется при inference | Высокая | Активный кулер + корпус с вентиляцией |
| Камера не видит симптомы с расстояния | Средняя | Wide-угол + тест с разного расстояния; возможно, нужна вторая камера |
| Модель плохо детектирует на общем виде | Высокая | Собственные данные с Pi камеры, не с телефона |
| WiFi нестабилен в поле | Средняя | Ethernet или LTE-модем |
| SD-карта деградирует | Низкая | Логи на RAM disk, ротация |
| Питание отключается | Средняя | UPS HAT или автоматический рестарт |

---

## 11. Альтернативы

| Вариант | Плюсы | Минусы |
|---|---|---|
| **Raspberry Pi 5 + Camera** | Гибкость, Python, дёшево | Самостоятельная сборка |
| Jetson Nano | GPU inference быстрее | Дороже, сложнее |
| ESP32-CAM | Дёшево, компактно | Слабый CPU, нет ONNX |
| Готовая IP-камера + сервер | Просто | Нет on-device inference |
| Смартфон на штативе | Уже есть | Батарея, перегрев, не 24/7 |
