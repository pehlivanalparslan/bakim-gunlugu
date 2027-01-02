# Bulutta çalıştırma

Aynı imaj Google Cloud, AWS veya herhangi bir Kubernetes kümesinde çalışır. Ev bilgisayarında kullanım değişmez ve bunların hiçbirini istemez.
**4-5 kişi için en ucuz yol: [Cloud Run + Supabase, ücretsiz sınırlar içinde](google/ucretsiz/README.md).** Bu sayfa daha büyük kurulumları ve genel yapıyı anlatır.
Google ve AWS kurulumları **gerçek bir hesapta denenmedi**; neyin denendiği [aşağıda](#neler-denendi).

## Yapı

```mermaid
flowchart LR
  telefon[Telefon ve web] -->|HTTPS| lb[Yük dengeleyici]
  lb --> api[API ve web<br>birden çok kopya]
  api --> db[(PostgreSQL<br>şifreli kayıtlar)]
  gorev[Canlı şeker görevi<br>tek kopya] --> db
  gorev --> kaynak[Dexcom, Libre, Nightscout]
  gorev --> apple[Apple bildirimleri]
  api -.->|metrik, iz| toplayici[OpenTelemetry toplayıcı]
  gorev -.-> toplayici
  api -.->|JSON satırlar| gunluk[Merkezi günlük]
```

**Neden mikroservis değil:** Günlük, rapor, doz hesabı ve bakım aynı kayıtları aynı anda okur. Ayrı servislere bölmek bu hesaplara ağ çağrısı,
yarım kalan işlem ve ayrı veritabanları ekler; tek aile ölçeğinde karşılığı yoktur. Bu yüzden sunucu tek ve modülerdir. Çalışma biçimi gerçekten
farklı olan tek parça ayrılmıştır: API istek geldikçe açılıp kapanabilir, canlı şeker görevi ise sürekli ve tek kopya çalışmalıdır. İkisi aynı
imajdır, `PUSH_WORKER` ile seçilir.

**Neden Redis ve Elasticsearch yok:** Oturumlar, yanlış şifre sayacı ve kopyalar arası eşgüdüm PostgreSQL'dedir; bu yükte Redis yalnız yeni bir ücret ve
arıza noktası olurdu. Kayıtlar şifreli olduğu için Elasticsearch onları arayamaz; araması için sağlık verisini açık kopyalamak gerekir. Günlük
satırları ise bulutun kendi aracına gider. Elastic istenirse uygulama değişmeden yalnız toplayıcının ayarına eklenir. Redis, oturum veya istek
sayısı veritabanını zorlarsa Spring Session'ın Redis bağlantısıyla eklenir.

**Değiştirilebilir parçalar:** anahtarın yeri (`KeySource`), fotoğraf servisi (`MealPhoto`), yapay zeka yorumu (`Assistant`), veritabanı (JDBC adresi), izleme (OTLP adresi).

## Ayarlar

| Değişken | Anlamı |
|---|---|
| `DIARY_KEY` | Kayıtların şifre anahtarı: `openssl rand -base64 32`. **Kaybolursa kayıtlar açılamaz**; kasanın dışında da bir kopyasını saklayın |
| `DIARY_SETUP_CODE` | İlk şifreyi belirlerken sorulan, sizin seçtiğiniz en az 16 karakterlik kod: `openssl rand -hex 10` |
| `DATABASE_URL`, `DATABASE_USER`, `DATABASE_PASSWORD` | PostgreSQL. Ağ üzerinden doğrudan bağlanılıyorsa adrese `?sslmode=verify-full&sslrootcert=...` ekleyin |
| `DIARY_CONSENT` | Varsayılan `true`: günlük sahibi web'de aydınlatma metnini onaylamadan kayıt alınmaz. Yalnız kendi aileniz için `false` |
| `DIARY_CONTROLLER`, `DIARY_PLACE` | Onay açıksa zorunlu, metinde yazar: veri sorumlusunun adı ve başvuru adresi; verinin durduğu yer |
| `DATABASE_POOL` | Kopya başına en çok veritabanı bağlantısı; varsayılan 4 |
| `TELEMETRY`, `OTEL_EXPORTER_OTLP_ENDPOINT` | `true` ise metrik ve izlerin gideceği toplayıcı |
| `TRACE_SAMPLING` | İzlenen isteklerin oranı, 0 ile 1 arası; varsayılan 1 |
| `PUSH_WORKER` | `true` yalnız canlı şeker görevinde; aynı anda tek kopya |
| `PUSH_TICK_CODE` | En az 32 karakter. Verilirse görev kendi zamanlayıcısıyla değil, bu kodla dakikada bir çağrılan `/api/v1/push-tick` ile çalışır; istek yokken duran Cloud Run içindir |
| `PUSH_APPLE_KEY_FILE`, `PUSH_APPLE_KEY_ID`, `PUSH_APPLE_TEAM_ID` | Apple anahtarı; API ve görev ikisi de ister |
| `AI_SERVICE`, `ANTHROPIC_API_KEY` | `claude` ve Anthropic anahtarı ise isteğe bağlı yapay zeka yorumu; ücretlidir |
| `PLANS_ENABLED` | `true` ise ücretsiz, bireysel ve aile paketleri geçerli olur; yalnız `DIARY_MANY=true` ile. Varsayılan kapalıdır, her özellik açıktır |
| `APPOINTMENTS_MODE` | `sample` ise uydurma uzmanlarla randevu ve görüşme bölümü görünür. Varsayılan `off`; gerçek uzman kipi yoktur |
| `APPOINTMENTS_VIDEO_URL`, `APPOINTMENTS_VIDEO_KEY`, `APPOINTMENTS_VIDEO_SECRET` | LiveKit adresi (`wss://`) ve anahtarı; üçü birlikte verilir. Verilmezse görüşme ekranı bağlantısız açılır |

Gizli değerleri depoya koymayın; bulutun gizli bilgi kasasında tutun. Sunucu yalnız yük dengeleyicinin arkasında olmalıdır: HTTPS bilgisini ondan
alır, HTTPS'siz gelen isteği reddeder.

Evdeki günlük `kopyala` komutuyla taşınır; aynı komut yedek alır ve yedekten döner ([nasıl](google/ucretsiz/README.md#evdeki-günlüğü-taşıma)).

## Bilgisayarda deneme

```bash
sh deploy/compose/hazirla.sh
docker compose -f deploy/compose/compose.yaml up --build
```

Günlük <https://localhost:8443>, izleme <http://localhost:3000> (hazır pano: "Bakım Günlüğü"). Uçtan uca sınama: `sh deploy/compose/dene.sh`.

Kubernetes için imajı kümeye yükleyip `kubectl apply -k deploy/k8s/overlays/local`.

## Google Cloud

Önerilen başlangıç Cloud Run'dır: istek yokken kapanır, küme yönetimi istemez.

1. Bir proje, Artifact Registry deposu ve Cloud SQL (PostgreSQL 17) örneği oluşturun; `gunluk` adlı veritabanını ve kullanıcısını açın, otomatik yedeği açık bırakın.
2. `gunluk` hizmet hesabı oluşturup yalnız `cloudsql.client`, `secretmanager.secretAccessor`, `cloudtrace.agent` ve `monitoring.metricWriter` rollerini verin.
3. Secret Manager'da `gunluk-diary-key`, `gunluk-setup-code` ve `gunluk-database-password` değerlerini oluşturun.
4. `docker build --platform linux/amd64 -t BOLGE-docker.pkg.dev/PROJE/gunluk/bakim-gunlugu:SURUM . && docker push ...`
5. `google/cloud-run.yaml` içindeki yerleri (aydınlatma ayarları dahil) doldurup komutunu çalıştırın. Hizmete giriş kendi şifresiyle korunur; Cloud Run'da herkese açık erişime izin verin.

Cloud Run günlük satırlarını, istek sayısını ve sürelerini kendisi toplar. İlk istek, kapalı sunucu açılırken yaklaşık 6 saniye sürer
(bir işlemcili kapsayıcıda ölçüldü); istemiyorsanız `minScale: "1"` yapın. Canlı şeker görevi için aynı imajı `PUSH_WORKER=true` ile, tek örnekli bir
Cloud Run worker pool olarak çalıştırın.

Kubernetes (GKE Autopilot): `k8s/overlays/google` içindeki yerleri doldurun, `gunluk` ad alanında aynı adlı Secret'ı yukarıdaki değişkenlerle oluşturun,
`kubectl apply -k` ile kurun. Google hizmet hesabını Kubernetes'tekine Workload Identity ile bağlayın.

## AWS

App Runner yeni müşterilere kapalıdır; sunucusuz seçenek ECS Express Mode'dur. En az bir kopya hep açık kalır. Lambda uygun değildir: istek boyutu
sınırı büyük belgeleri reddeder.

1. ECR deposu ve aynı ağda RDS PostgreSQL oluşturun; gizli değerleri Secrets Manager'a koyun.
2. [AWS'nin başlangıç sayfasındaki](https://docs.aws.amazon.com/AmazonECS/latest/developerguide/express-service-getting-started.html) iki IAM rolünü oluşturun; çalıştırma rolüne bu gizli değerleri okuma izni ekleyin.
3. Hizmeti kurun:

```bash
aws ecs create-express-gateway-service --service-name bakim-gunlugu \
  --execution-role-arn arn:aws:iam::HESAP:role/ecsTaskExecutionRole \
  --infrastructure-role-arn arn:aws:iam::HESAP:role/ecsInfrastructureRoleForExpressServices \
  --cpu 512 --memory 1024 --health-check-path /readyz \
  --scaling-target '{"minTaskCount":1,"maxTaskCount":2}' \
  --primary-container '{"image":"HESAP.dkr.ecr.BOLGE.amazonaws.com/bakim-gunlugu:SURUM","containerPort":8080,
    "environment":[{"name":"DATABASE_URL","value":"jdbc:postgresql://RDS_ADRESI:5432/gunluk?sslmode=require"},{"name":"DATABASE_USER","value":"gunluk"},{"name":"DIARY_CONSENT","value":"false"}],
    "secrets":[{"name":"DATABASE_PASSWORD","valueFrom":"ARN"},{"name":"DIARY_KEY","valueFrom":"ARN"},{"name":"DIARY_SETUP_CODE","valueFrom":"ARN"}]}'
```

Kubernetes (EKS): `k8s/overlays/aws`; adımlar dosyanın başındadır. Toplayıcının rolüne X-Ray ve CloudWatch yazma izni verin.

## İzleme

- **İzler:** Her istek ve canlı şeker görevinin her okuması. Adres kalıbı yazılır (`/api/v1/days/{day}`), gerçek adres yazılmaz.
- **Metrikler:** `http.server.requests`, `account.attempts` (ok, wrong, blocked), `live.push.update`, `live.push.reading.age`, bellek ve veritabanı bağlantıları.
- **Günlük:** Satır başına bir JSON; `traceId` ile isteğin izine bağlanır.
- **Yazılmayanlar:** şeker, doz, yemek adı, kayıt günü ve kimliği, şifre, anahtar, hata iletisi. `TelemetryTest` bunu denetler. Kendi eklediğiniz günlük
  satırına kayıt içeriği koymayın.
- **Önerilen uyarılar:** 5 dakikada 10'dan çok `wrong` veya `blocked`; sunucu hatası oranı %5'in üstünde; uzaktan güncelleme açıkken `live.push.reading.age` 900 saniyenin üstünde.

Bulutun kendi istek günlükleri (Cloud Run, ALB) gerçek adresi, yani bakılan günü yazar; değer içermez. Saklama süresini kısa tutun.

## Maliyet

Aylık, vergi hariç, liste fiyatlarından hesapladığım tahmin (24 Aralık 2026). Bölgeye göre değişir.

| Seçenek | Yaklaşık | Nereden geliyor |
|---|---|---|
| Google Cloud Run | 10–15 dolar | En küçük Cloud SQL (8–9) ve 10 GB disk; Cloud Run çoğunlukla ücretsiz hakkın içinde |
| Google Kubernetes | 55–65 dolar | Kopyalar, yük dengeleyici, Cloud SQL; bir kümenin yönetim ücretini aylık kredi karşılar |
| AWS ECS Express | 50–65 dolar | Hep açık bir kopya (18), yük dengeleyici (16), RDS (12–14), disk ve IP adresleri |
| AWS Kubernetes | 150 dolardan çok | Yalnız küme yönetimi 73 |

Canlı şeker görevi Cloud Run worker pool olarak ayda yaklaşık 33 dolar ekler. Kaynaklar:
[Cloud Run](https://cloud.google.com/run/pricing), [Cloud SQL](https://cloud.google.com/sql/pricing), [GKE](https://cloud.google.com/kubernetes-engine/pricing),
[EKS](https://aws.amazon.com/eks/pricing/), [Fargate](https://aws.amazon.com/fargate/pricing/), [ALB](https://aws.amazon.com/elasticloadbalancing/pricing/).

## Neler denendi

| Denenen | Denenmeyen |
|---|---|
| İmaj, iki kopya, PostgreSQL, HTTPS, metrik, iz ve merkezi günlük (`dene.sh`); Kubernetes kurulumu yerel bir kümede (kind 1.34): sürüm yenilenirken ve bir kopya silinirken hata alan istek olmadı; Google ve AWS toplayıcı ayarlarının sözdizimi | Gerçek Google veya AWS hesabı, Google'a özgü Kubernetes nesneleri, Cloud Run dosyası, yük altında ölçekleme |
