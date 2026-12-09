# SanalOrt — rootsuz uygulama sanallaştırma

Kendi adı/paket kimliği (`app.sanalort.sandbox`) olan, Parallel Space mantığında çalışan bir
sanal ortam uygulaması. Çekirdek: NewBlackbox (Apache-2.0), bkz. `NOTICE`.

## Derleme (bilgisayarsız, telefondan)
1. GitHub'da boş bir depo aç, bu klasörün içeriğini yükle (web arayüzünden "Add file > Upload").
2. **Actions** sekmesi > "SanalOrt APK" > **Run workflow**.
3. Bitince çalıştırmanın sayfasındaki **Artifacts** bölümünden `SanalOrt-debug-apk` zip'ini indir, APK'yı kur.
4. İlk açılışta "tüm dosyalara erişim" iznini ver.

## Sanal root: gerçek root'tan farkı
| | Gerçek root | SanalOrt sanal root |
|---|---|---|
| Linux uid | 0 | Değişmez (uygulamanın kendi uid'i) |
| Sistem dosyaları (/system, /data) yazma | Evet | Hayır |
| Diğer uygulamaların verisi | Okunur | Hayır |
| iptables, mount, kernel, ayar değiştirme | Evet | **Hayır** |
| `su -c komut` çağrısı | Gerçek yetkiyle | Sanal ortamdaki uygulamanın `su` çağrısı `vsu` köprüsüne gider; komut **aynı uid** ile çalışır |
| Sanal dosya sistemi | – | Sanal /sdcard ve uygulama başına izole veri dizini (motor sağlar), `vroot/home`, `vroot/tmp` |

Anahtar tek merkezdedir. Kapalıyken `su` çağrısı "sanal root kapalı" hatasıyla biter.
Açma/kapama sonrası sanal uygulamaları yeniden başlatın (yönlendirme süreç başlarken kurulur).
Gerçek uid 0 isteyen uygulamalar (örn. gerçek sistem ayarı değiştirenler) çalışmaz; çalışmış gibi gösterilmez.

## Bilinen sınırlar (test edilmedi / desteklenmeyenler)
- Bu proje yazıldığı ortamda **derlenmedi ve cihazda test edilmedi**. İlk derleme hata verebilir.
- Hedef SDK 28'dir (motorun uygulama içi `exec` ve hook'ları için gerekli); Android 12'de "eski sürüm" uyarısı çıkabilir.
- Banka, Play Integrity/SafetyNet isteyen, anti-hile korumalı oyunlar ve Google hizmetlerine sıkı bağlı uygulamalar çalışmayabilir.
- `vsu` ile çalıştırılan alt süreçlerin motorun dosya yönlendirmesinden yararlanıp yararlanmadığı cihazda doğrulanmadı.
- Çekirdek menüsündeki bazı ikincil ekranlar (Sahte Konum, Xposed) hâlâ İngilizce.
