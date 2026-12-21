<h1 align="center"><img src="docs/media/swipe-hero.svg" alt="Swipe: порядок в галерее одним свайпом" width="1280"></h1>

<p align="center"><img src="docs/media/swipe-badges.svg" alt="Лицензия MIT. Android 11 и новее. Целевая версия iOS — 15 и новее." width="420"></p>

Разберите фото и видео по одной карточке. **Вправо — оставить. Влево — в очередь на удаление.** Ошиблись? Отмените последнее решение. Сам свайп ничего не удаляет.

**[Скачать Swipe.apk для Android](https://github.com/chokyqqe/Swipe/releases/download/android-v0.1.5/Swipe.apk)** · [Релиз 0.1.5](https://github.com/chokyqqe/Swipe/releases/tag/android-v0.1.5) · [Контрольная сумма](docs/releases/0.1.5.md#проверка-apk)

Универсальный APK для Android 11 и новее. Это тестовая сборка с отладочной подписью, не версия из магазина.

> [!IMPORTANT]
> **iOS-версия не протестирована на iPhone.** iOS 15.0 — цель сборки, а не подтверждённая совместимость. Для запуска на устройстве требуется подпись Apple.

<!-- SWIPE_GALLERY_START -->

## Как выглядит Swipe на Android

<table>
<tr>
<td align="center"><img src="docs/screenshots/gallery.png" width="245" alt="Галерея Swipe: фото и кнопки решений"><br><strong>Галерея</strong></td>
<td align="center"><img src="docs/screenshots/queue.png" width="245" alt="Очередь Swipe перед подтверждением Android"><br><strong>Очередь на удаление</strong></td>
</tr>
<tr>
<td align="center"><img src="docs/screenshots/preview.png" width="245" alt="Полноразмерный предпросмотр фотографии в Swipe"><br><strong>Предпросмотр</strong></td>
<td align="center"><img src="docs/screenshots/guide.png" width="245" alt="Первый запуск Swipe: подсказка о двух свайпах"><br><strong>Подсказка при первом запуске</strong></td>
</tr>
</table>

Снято в Android-эмуляторе на APK Swipe 0.1.5. На экранах только созданные для теста пейзажи. [Запуск](https://github.com/chokyqqe/Swipe/actions/runs/50883142627) · [Данные проверки](docs/screenshots/provenance.json).

<!-- SWIPE_GALLERY_END -->

## Как это работает

- **Выберите порядок.** По дате, размеру, типу или альбому; можно перемешать карточки.
- **Рассмотрите детали.** Тапните по фото или видео для предпросмотра. Масштабируйте двумя пальцами. У видео есть звук и шкала времени.
- **Перепроверьте очередь.** Уберите из неё всё, что хотите сохранить. Только отдельное подтверждение Android переносит выбранные файлы в корзину.

Swipe для Android не запрашивает доступ к сети. Фото, видео и история решений не отправляются на сервер Swipe.

## Сборка и участие

- **Android:** [собрать APK и запустить проверки](android/README.md#собрать).
- **iPhone:** [проект Xcode, сборка IPA и подпись](ios/README.md). Сборки запускаются вручную в [GitHub Actions](https://github.com/chokyqqe/Swipe/actions).
- **Вклад:** [как сообщить об ошибке или предложить исправление](CONTRIBUTING.md). Для отчётов используйте тестовые фото и видео, не личную медиатеку.

Код Swipe распространяется по [MIT](LICENSE). Шрифт Montserrat и другие [сторонние компоненты](THIRD_PARTY_NOTICES.md) сохраняют свои лицензии.
