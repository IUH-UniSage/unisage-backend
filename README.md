# Backend Java

Service master-data (Auth, User, RBAC, Department, Category, ChatModel, Document, Conversation, Message) của hệ thống Unisage, chạy ở context-path `/api/v1`, cổng mặc định **8401**. Được gọi qua API Gateway ở prefix `/api/v1/master/**`, hoặc gọi thẳng khi dev.

## Cấu hình môi trường

Copy `.env.example` thành `.ENV` rồi chỉnh giá trị cho phù hợp (DB, JWT, mật khẩu superadmin mặc định, ...).

```bash
cp .env.example .ENV
```

## Chạy bằng IDE (chỉ chạy Database bằng Docker)

1. Trong `.ENV`, để trống profile Docker:

```ini
COMPOSE_PROFILES=
```

2. Khởi chạy Database:

```bash
docker compose up -d
```

3. Chạy ứng dụng bằng IDE hoặc chạy lệnh:

```bash
./mvnw spring-boot:run
```

## Chạy hoàn toàn bằng Docker

1. Trong `.ENV`, bật profile `app`:

```ini
COMPOSE_PROFILES=app
```

2. Build ứng dụng:

```bash
./mvnw clean package -DskipTests
```

3. Khởi chạy Docker:

```bash
docker compose up -d --build
```

## Bật sao lưu Database định kỳ

Chức năng Full, Differential và Transaction Log cần `pg_basebackup` PostgreSQL 17,
WAL archive và thư mục restore dùng chung với PostgreSQL. Cách khởi động được hỗ trợ
đầy đủ nhất là chạy backend bằng Docker profile `app`:

```powershell
Copy-Item .env.example .ENV
# Trong .ENV: COMPOSE_PROFILES=app
# Với DB dev: để APP_PROFILE trống. Chỉ dùng APP_PROFILE=eval sau khi assistant_eval đã tồn tại.
.\mvnw.cmd clean package -DskipTests
docker compose --profile app up -d --build
```

Sau khi đăng nhập bằng `SUPER_ADMIN`, vào **Cài đặt hệ thống > Bảo trì** và bật
**Bật sao lưu tự động** (`maintenance.backup.enabled=true`). Các tham số Full,
Differential, Transaction Log, Qdrant và retention được đọc lại từ SystemSetting
mỗi phút, không cần khởi động lại backend.

Kiểm tra hạ tầng backup:

```powershell
docker ps
docker exec unisage-postgres psql -U postgres -Atc "SHOW summarize_wal; SHOW archive_mode;"
docker exec backend-java pg_basebackup --version
docker exec unisage-postgres psql -U postgres -d assistant_DB -c `
  "SELECT backup_type,status,scheduled_for,finished_at,error_message FROM backup_runs ORDER BY started_at DESC LIMIT 10;"
```

Kết quả cần có:

- `summarize_wal=on` để tạo Differential.
- `archive_mode=on` để lưu Transaction Log và PITR.
- `pg_basebackup` cùng major version 17 với PostgreSQL server.
- Các run trong `backup_runs` chuyển từ `RUNNING` sang `SUCCEEDED`.

Nếu chạy backend trực tiếp trên Windows thay vì Docker, phải tự cài PostgreSQL 17
client và cấu hình `BACKUP_PG_BIN_DIR`, `BACKUP_WAL_ARCHIVE_DIR`,
`BACKUP_RESTORE_DIR`. Nếu thiếu một trong các thành phần này, Full/WAL/restore có
thể không chạy dù giao diện SystemSetting vẫn hiển thị lịch.

Không kiểm tra restore trực tiếp trên database đang sử dụng. Hãy restore thử trên
một PostgreSQL cô lập trước khi xem một bộ backup là đã được xác nhận hoàn chỉnh.

## Chạy nhiều bản backend

Các job `@Scheduled`, seed `DataInitializer` và việc đánh FAILED các backup/restore bị
gián đoạn lúc khởi động chỉ được chạy ở một bản. Biến `APP_SINGLETON_TASKS_ENABLED`
(mặc định `true`) bật/tắt toàn bộ phần này. Khi chạy nhiều bản (k3s StatefulSet), chỉ pod
`backend-0` đặt `true`, các pod còn lại đặt `false` và chỉ phục vụ request.

## Chạy production trên k3s (Cloudflare Tunnel)

Kubelet gọi thẳng vào pod ở cổng `8401` (không qua Gateway, không có JWT). Hai đường dẫn
probe là public (`PredefinedPublicPaths`):

| Probe | Đường dẫn | Kiểm tra |
| --- | --- | --- |
| liveness | `GET /api/v1/actuator/health/liveness` | Chỉ `livenessState`: vẫn 200 khi agent, gateway, MinIO hay DB chết, nên pod không bị restart vì service khác. |
| readiness | `GET /api/v1/actuator/health/readiness` | `readinessState` + `db`: 200 khi DB lên, 503 khi DB không kết nối được. |

`/api/v1/actuator/health` giữ nguyên như cũ (tổng hợp cả agent/gateway/minio/redis, chỉ trả
`status`), không dùng làm probe. Khi DB chết, readiness chờ tối đa
`spring.datasource.hikari.connection-timeout` (30 giây) mới trả 503, nên `timeoutSeconds` của
probe ngắn hơn thì kubelet tính là timeout, kết quả vẫn là not-ready.

Biến môi trường cho production (ngoài các biến DB/JWT/MinIO thông thường):

```ini
APP_PROFILE=prod
# Profile prod không khởi động nếu thiếu 2 biến này: secret >= 32 ký tự, khác giá trị mặc định
INTERNAL_SECRET_KEY=...
INTERNAL_ALLOWED_CIDRS=10.42.0.0/16
APP_COOKIE_SECURE=true
MINIO_PUBLIC_ENDPOINT=https://unisage-files.bhub.id.vn
BACKUP_WAL_ARCHIVE_DIR=
BACKUP_RESTORE_DIR=
```

- `INTERNAL_ALLOWED_CIDRS=10.42.0.0/16`: dải pod CIDR của k3s. Chỉ áp cho `/internal/**`
  (agent gọi thẳng backend); không chặn probe, kubelet gọi từ IP của node vẫn qua.
- `APP_COOKIE_SECURE=true` (`app.cookie.secure`, dùng trong `CookieUtil`): cookie access/refresh
  token và guest session có cờ `Secure`, vì người dùng vào qua HTTPS của Cloudflare. Để `false` chỉ khi dev bằng http.
- `MINIO_PUBLIC_ENDPOINT`: host dùng để ký link tải file (presigned URL) cho trình duyệt. Việc
  ký không gọi mạng tới host này vì region đã cố định qua `MINIO_REGION` (mặc định `us-east-1`).
  Đừng đặt `MINIO_REGION` rỗng (khi đó SDK gọi GetBucketLocation qua tunnel); nếu MinIO server
  cấu hình region khác thì đặt `MINIO_REGION` trùng với region đó.
- `BACKUP_WAL_ARCHIVE_DIR` để trống: tắt Transaction Log. Lịch Transaction Log bị bỏ qua (chỉ
  ghi một dòng WARN sau mỗi lần khởi động, khi sao lưu tự động và lịch Transaction Log đang bật), nút chạy tay WAL bị từ chối
  (`BACKUP_TYPE_NOT_MANUAL`), restore theo thời điểm (PITR) không có. Full, Differential và
  Qdrant vẫn chạy như thường.
- `BACKUP_RESTORE_DIR` để trống: tắt restore Postgres từ app. Trang Bảo trì báo restore không
  khả dụng, yêu cầu restore bị từ chối (`BACKUP_RESTORE_UNAVAILABLE`); lúc khởi động và mỗi
  tick backup không quét thư mục restore nên không có lỗi lặp lại. Restore Qdrant không dùng
  biến này.

## Database migration (Flyway)

Schema được quản lý bằng Flyway thay vì để Hibernate tự sinh (`spring.jpa.hibernate.ddl-auto=validate`
— Hibernate chỉ kiểm tra mapping có khớp DB không, không tự sửa gì). Migration nằm ở
`src/main/resources/db/migration/`, đặt tên `V{n}__mo_ta.sql` theo thứ tự tăng dần.

**Không cần lệnh riêng để chạy migrate** — Flyway tự chạy khi app khởi động (`./mvnw spring-boot:run`
hoặc chạy qua Docker/IDE như bình thường), áp mọi migration còn thiếu rồi mới tới bước Hibernate
validate. Log sẽ hiện dòng kiểu:

```
o.f.core.internal.command.DbMigrate : Migrating schema "public" to version "1 - baseline schema"
o.f.core.internal.command.DbMigrate : Migrating schema "public" to version "2 - audit fields user relation"
o.f.core.internal.command.DbMigrate : Successfully applied 2 migrations to schema "public", now at version v2
```

**Thêm migration mới**: tạo file `V{n+1}__mo_ta_ngan.sql` trong `src/main/resources/db/migration/`,
viết SQL thuần, rồi chạy app như bình thường — Flyway tự phát hiện và áp dụng, ghi lại vào bảng
`flyway_schema_history`. Không sửa lại migration đã áp dụng rồi (Flyway sẽ báo lỗi checksum lệch) —
luôn tạo file version mới.

**Nếu máy bạn đang có DB dev từ trước khi dự án dùng Flyway** (DB được tạo hoàn toàn bằng
`ddl-auto=update` cũ, chưa từng có bảng `flyway_schema_history`): lần chạy app đầu tiên sau khi
pull thay đổi này, Flyway sẽ tự tạo `flyway_schema_history` và **baseline** DB đó ở version được
cấu hình sẵn (`spring.flyway.baseline-version` trong `application.properties`) — coi như DB đã ở
đúng version đó, không chạy lại migration cũ. Điều này chỉ đúng nếu schema DB của bạn khớp với
đúng version baseline; nếu không chắc, cách an toàn nhất là xóa DB dev và tạo lại từ đầu
(`docker compose down -v` rồi `docker compose up -d` — xem `docs/adr/0002-audit-fields-user-relation.md`
và `docs/adr/0003-adopt-flyway-migrations.md` để biết lý do đây là thay đổi chấp nhận mất dữ liệu
dev).

## Chạy bằng Dev Container (VS Code)

Mở thư mục này bằng "Reopen in Container" — devcontainer chỉ khởi động service `unisage-db`, không chạy sẵn app. `postCreateCommand` chỉ tải dependency, sau khi container mở xong chạy thủ công:

```bash
sh ./mvnw spring-boot:run
sh ./mvnw test
```

App sẽ nghe ở cổng `8401` (đã khai báo trong `forwardPorts` để VS Code tự forward ra `localhost`).
