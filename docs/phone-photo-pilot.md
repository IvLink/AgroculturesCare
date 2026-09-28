# Пилот: фото с телефона → healthy / предполагаемая фитофтора

Папки `model/photo/healthy_camera` (22 снимка примерно трёх кустов) и
`model/photo/late_bight_camera` (143 снимка примерно 15 кустов) — собственные фото.
Пользователь принял метку «фитофтороз» по осмотру; другие причины симптомов не
исключены. Это **пилотные метки**, не подтверждённый агрономом диагноз.
Оригиналы не изменяются. Количество кустов важнее числа похожих кадров.

## Подготовлено на ПК

- `tomato9_phone_photo_audit.py`: открываемость, SHA-256, пересечения между
  папками и пробный прогон двух прежних ONNX-моделей. После чистки: 165 уникальных
  файлов, точных конфликтов нет. Папка healthy: 17 из 22 выданы старой моделью
  за `Late_blight` (не оценка точности).
- `tomato9_phone_pilot_split.py`: **экспериментальное** разбиение по часам/дням
  съёмки: train 113/14, val 27/5, отдельный holdout 3/3
  (`Late_blight`/`healthy`). Одинаковые серии не разделяются; однако разные
  серии могут показывать один куст. Holdout на шести снимках не даёт
  статистически достоверной точности и не используется для выбора эпохи или порога.
- `tomato9_phone_pilot_bundle.py`: только эти фото и CSV с split в одном архиве:
  `C:\Users\vfree\AppData\Local\Temp\opencode\tomato9_phone_pilot_20260928.zip`
  (528 150 455 байт, SHA-256
  `812f5074d671649e5c2cf34a775afd3a8a5f6b893b654b6a028de5f43b9801ae`).
  Архив локальный: его не загружали в интернет.

## Подготовка candidate в Colab

Предыдущие веса `runs/tomato9_baseline/weights/best.pt` и PlantVillage
`Tomatos.zip`/`datasets/tomato9_manifest.csv` находятся в Google Drive AgroAI.
На ПК исходных `.pt` весов и CUDA/PyTorch нет; здесь обучение не запускалось.

1. Перенести архив и `tomato9_phone_pilot_colab.py` в уже существующий
   `/content/drive/MyDrive/AgroAI`, смонтировать Drive. Распаковать архив
   **в корень проекта** `/content/drive/MyDrive/AgroAI`: CSV окажется в
   `AgroAI/phone_pilot_split.csv`, фото — в
   `AgroAI/model/photo/{healthy_camera,late_bight_camera}`.
2. Восстановить **прежний** `/content/tomato9` существующим
   `tomato9_restore_colab.py`;
   заново генерировать случайный split нельзя. Выбрать GPU, установить
   `ultralytics==8.4.150`.
3. Запустить сначала `--prepare-only`, затем smoke и обучение:

```sh
python tomato9_phone_pilot_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv --prepare-only
python tomato9_phone_pilot_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv --smoke
python tomato9_phone_pilot_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
```

Скрипт проверяет хэши manifest, прежних весов и фото. К train добавляются по
100 **train** PlantVillage на каждый из девяти классов, к val — по 20 **val**.
У здоровых фото train четыре реплики (14 разных фото остаются только 14
независимыми примерами); test PlantVillage и телефонный holdout в обучение и
выбор весов не попадают. Итоговый `best.pt` — **candidate**, а не новая модель
для приложения. Сначала сравнить его с baseline на тех же val и отдельно
проверить реальную камеру; при такой слабой метке не заявлять медицинскую /
агрономическую точность и не включать автоматический переход в RAG.

После появления агрономов и новых сезонов собрать 200–300 проверенных и
разнообразных снимков каждой болезни с разных растений и повторить обучение
классификатора. Raspberry Pi потребует ещё и отдельной модели для общего вида
растений; транспорт сигнала и телефонный RAG от числа классов не зависят.

## После первого запуска обучения в Colab

Кандидат `runs/tomato9_phone_pilot_v1/weights/best.pt` обучен с early stopping:
эпоха 6 из 11, `top1_acc=0.995` на совокупных 212 validation-файлах. В их числе
180 PlantVillage и **только 32 собственных фото** (27 предполагаемых больных,
5 здоровых); смешанная цифра не означает, что камера распознаёт здоровые листья.
Весов в телефоне ещё нет.

Положить `tomato9_phone_pilot_evaluate_colab.py` в корень существующего
`/content/drive/MyDrive/AgroAI` и сравнить два `.pt` на **одних и тех же**
снимках, раздельно по источнику и классу:

```sh
python /content/drive/MyDrive/AgroAI/tomato9_phone_pilot_evaluate_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
```

Отчёт создаётся под `runs/tomato9_phone_pilot_v1/phone_pilot_val_comparison/` в
Drive. Проверить `healthy/disease_actions` (ложные рекомендации на нормальном
листе), `Late_blight/accepted_correct` и результаты старых девяти классов.
На имеющейся телефонной val: старая модель дала 4 ложных disease actions из 5
healthy и 12 верных уверенных Late_blight из 27; кандидат — **0 из 5** ложных
действий и **25 из 27** уверенных Late_blight (другие два — неопределённые).
По прежней PlantVillage val: baseline 179/180 и кандидат 180/180 top1.
Это перспективный результат, но пять здоровых фото и слабые метки не доказывают
качество на других растениях.

Прежний порог 0.90 пока не подбираем заново. **Однократный holdout уже выполнен:**
у baseline 2 ложных диагноза на 3 здоровых, у candidate **1 ложный диагноз** на
3 здоровых; по трём предполагаемым Late_blight candidate выдал 3/3 верных.
Шесть кадров с неизвестной независимостью кустов не дают надёжной оценки и
не подходят для подбора порога. Повторять подбор на открытом holdout нельзя;
автоматический RAG по камере остаётся выключенным.

На телефоне остаётся **INT8 QDQ**, как у текущего classifier. FP32 ONNX — только
промежуточный результат экспорта `.pt` и эталон для проверки квантизации.
Скопировать **оба** скрипта `tomato9_phone_pilot_export_colab.py` и
`tomato9_phone_pilot_quantize_colab.py` в существующий
`/content/drive/MyDrive/AgroAI`, затем в том же Colab-runtime выполнить по
порядку (если отсутствуют библиотеки: `pip install onnx onnxruntime==1.29.0`):

```sh
python /content/drive/MyDrive/AgroAI/tomato9_phone_pilot_export_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
python /content/drive/MyDrive/AgroAI/tomato9_phone_pilot_quantize_colab.py --phone-root /content/drive/MyDrive/AgroAI/model/photo --phone-manifest /content/drive/MyDrive/AgroAI/phone_pilot_split.csv
```

Экспорт сверит SHA `best.pt` с сохранёнными отчётами и сравнит PyTorch с FP32
ONNX на идентичных validation-тензорах. Квантизация использует **только train**:
64 PlantVillage на каждый из девяти классов плюс 14 уникальных здоровых и 56
предполагаемых больных телефонных снимков, всего 646. Перед запуском проверит,
что препроцессинг калибровки совпадает с FP32 reference. Сравнит FP32 и INT8
раздельно на phone val и PlantVillage val при фиксированном пороге 0.90;
**holdout повторно не используется**. Выходной экспериментальный
`runs/tomato9_phone_pilot_v1/export/tomato9_phone_pilot_int8_qdq.onnx`
и два контракта — **на Drive**, действующая INT8 в приложении не заменяется.
До установки нужны результаты квантизации, ONNX/Android parity, gate и реальный
CameraX crop. При 1/3 ложном диагнозе здорового листа нельзя включать RAG
автоматически.

Если первый запуск уже создал `runs/tomato9_phone_pilot_v1/weights/best.onnx`,
**ничего не удалять**: актуальный `tomato9_phone_pilot_export_colab.py` использует
этот файл повторно после проверки PyTorch/ONNX parity. Полностью подготовленный
`export/` с верными SHA также используется повторно; неполные/чужие артефакты
скрипт не перезаписывает.

## Локальная проверка INT8-кандидата

Получены артефакты в `model/phone_pilot/`. SHA-256 кандидата
`tomato9_phone_pilot_int8_qdq.onnx`:
`da504e0d0415445adeee3bd4356d93a329b9db2b8680cfd9d47f96135eb64719`.
Хэши FP32, INT8 и manifest совпали с контрактами. ONNX Runtime на ПК подтвердил
одинаковые top1 для FP32/INT8 на восьми эталонных validation-тензорах. В Colab
INT8 сохранил все top1 на phone/PV val, но один из пяти здоровых перешёл из
уверенного healthy в «не уверен» (здоровых: 2 Healthy, 3 Uncertain).

Важно: на **отладочном CameraX crop** с зелёными листьями обе модели показывают
`Late_blight` с вероятностью ~0.997 (старая 0.997876, кандидат 0.996990).
Значит, обнадёживающие результаты на целых фото ещё не означают исправление
реального сценария камеры. На устройстве сравнение кандидата выполняется
отдельным `PhonePilotCandidateDeviceProbeTest`: модель и проверенный PNG
кладутся в тестовую папку `filesDir/tomato9/phone_pilot`; имя установленной
production-модели и автоматический RAG не меняются. Тестовый APK собран; запуск
на POCO F3 прошёл (2/2), совпал с локальным ONNX Runtime. Дополнительно на
телефоне 12 интернет-фото через gate и обе модели: кандидат всё ещё дал
уверенный ложный `Late_blight` на 2/4 из папки healthy (2/4 Uncertain) и
`Late_blight` на 6/8 из папки больных (2/8 Uncertain). Интернет-метки не
экспертные; это probe, а не accuracy. Снимок зелёных листьев сам по себе не удостоверяет
агрономическую метку, но требует исследования ROI/ракурса и новых независимых
примеров *реального CameraX crop* перед выводом о качестве.

На телефоне установлен обновлённый debug APK: если INT8-пилот с зафиксированным
SHA присутствует в `link.agroculturescare/files/tomato9/phone_pilot`, debug-камера
загружает именно его; release остаётся на прежней модели. Результат болезни
отображается как «Возможная болезнь», а кнопка «ПОЛУЧИТЬ РЕКОМЕНДАЦИИ»
отправляет **одно** событие RAG только после нажатия. Healthy, отказ gate и
Uncertain кнопки не получают. Это подтверждение пользователем предположения, не
автоматический диагноз; тесты ViewModel и сборки прошли. На разблокированном
POCO F3 проверена кнопка захвата: при закрытом камерном объективе gate вернул
«Наведите камеру на лист томата», RAG не стартовал. Лог подтвердил загрузку
INT8-пилота. Отдельный device-тест на сохранённом JPEG подтвердил ровно один
`DiagnoseDisease` после нажатия подтверждения (весь класс 3/3). Живой показ
карточки кандидата и выдача Gemma на настоящем листе ещё не проверены; снимок
на мониторе не заменяет CameraX-проверку.
