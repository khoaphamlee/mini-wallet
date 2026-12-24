# Kiến trúc Mini Wallet

Mini Wallet là một **modular monolith**: một ứng dụng Spring Boot chia module theo nghiệp vụ, dùng chung một PostgreSQL, Redis cho idempotency và rate limit, RabbitMQ cho sự kiện. Lý do chọn kiến trúc này nằm ở ADR 0001.

Tài liệu liên quan: [PRD](PRD.md) · [Database](database.md) · [OpenAPI](openapi.yaml) · [ADR](adr/)

## 1. Tổng quan hệ thống

```mermaid
flowchart TB
    user([Khách hàng / Admin])
    spa[React SPA<br/>trình duyệt]
    gw[Cổng thanh toán<br/>MOCK, sau là VNPay/MoMo sandbox]
    proxy[Caddy<br/>HTTPS, reverse proxy]

    subgraph app [Ứng dụng Spring Boot]
        auth[auth]
        wallet[wallet]
        transfer[transfer]
        payment[payment]
        ledger[ledger]
        notification[notification]
        common[common]
    end

    pg[(PostgreSQL)]
    redis[(Redis)]
    mq[[RabbitMQ]]
    mail[SMTP<br/>Mailpit khi chạy local]
    mon[Prometheus + Grafana]

    user --> spa
    spa -->|REST/JSON qua HTTPS| proxy
    gw -->|callback| proxy
    proxy --> app
    app --> pg
    app --> redis
    app -->|outbox relay| mq
    mq --> notification
    notification --> mail
    mon -->|scrape /actuator/prometheus| app
```

## 2. Module

| Module | Trách nhiệm | Được gọi bởi |
| --- | --- | --- |
| `auth` | Đăng ký, đăng nhập, JWT, refresh token, mã PIN | Controller, `transfer` (kiểm tra PIN, tìm người nhận) |
| `wallet` | Tạo ví, đọc số dư, khóa/mở ví, khóa dòng ví khi chuyển tiền | `auth` (tạo ví khi đăng ký), `transfer`, `payment` |
| `transfer` | Tra cứu người nhận. Chuyển tiền: kiểm tra nghiệp vụ, hạn mức, điều phối transaction | Controller |
| `payment` | Lệnh nạp tiền, gọi cổng thanh toán, xử lý callback, hết hạn lệnh treo | Controller, job |
| `transaction` | Sở hữu bảng `transactions`: tạo giao dịch, tìm theo idempotency key, truy vấn lịch sử | `transfer`, `payment`, `history` |
| `history` | Lịch sử giao dịch của người dùng: chỉ đọc, ghép dữ liệu từ `transaction`, `ledger`, `wallet`, `auth`. Dùng lại `Recipient` và `TransactionResponse` của `transfer` | Controller |
| `audit` | Ghi nhật ký hành động liên quan bảo mật, chung transaction với hành động | `auth`, `admin` |
| `admin` | Admin xem, khóa, mở ví: ghép `wallet`, `auth` (chủ ví) và `audit`. Tách riêng vì `wallet` không được phụ thuộc `auth` | Controller |
| `ledger` | Ghi dòng sổ cái, đọc số dư sau giao dịch | `transfer`, `payment`, `history` |
| `reconciliation` | Đối soát hằng đêm: so số dư, giao dịch và sổ cái bằng SQL | Job |
| `outbox` | Lưu sự kiện chung transaction với giao dịch, gửi sang RabbitMQ (ADR 0004) | `transfer`, `payment`, job |
| `notification` | Nhận sự kiện từ RabbitMQ, gửi email khi nhận tiền. Lấy tên và email từ `auth` lúc gửi | RabbitMQ listener |
| `common` | Xử lý lỗi, idempotency, logging, cấu hình, tiện ích thời gian và tiền | Mọi module |

Quy tắc phụ thuộc:

1. Module chỉ gọi module khác qua service công khai trong package `api` hoặc `application` của nó, không đụng repository hay entity của module khác.
2. Không có phụ thuộc vòng. `wallet`, `transaction` và `ledger` không biết gì về `transfer` hay `payment`.
   Ngoại lệ của quy tắc 1: `reconciliation` đọc thẳng các bảng `wallets`, `transactions`, `ledger_entries` bằng SQL (không dùng entity). Mỗi phép so sánh phải là **một** câu lệnh để thấy cùng một thời điểm dữ liệu. Gọi lần lượt service của từng module thì tiền chuyển ở giữa hai lần đọc sẽ gây báo động giả.
3. Kiểm tra quy tắc 1 và 2 bằng test ArchUnit hoặc Spring Modulith (`ApplicationModules.verify()`) chạy trong CI.

Cấu trúc package mỗi module:

```
com.khoaphamlee.wallet.transfer
  api/            TransferController, TransferRequest, TransactionResponse
  application/    TransferService (điều phối, @Transactional)
  domain/         TransferPolicy (quy tắc hạn mức, số tiền), các exception nghiệp vụ
  infra/          repository, truy vấn đặc thù
```

## 3. Luồng chuyển tiền

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant API as TransferController
    participant I as IdempotencyService (Redis)
    participant S as TransferService
    participant DB as PostgreSQL

    C->>API: POST /transfers (Idempotency-Key, toPhone, amount, pin)
    API->>I: begin(userId, key, requestHash)
    alt key đã xong
        I-->>API: kết quả đã lưu
        API-->>C: trả lại đúng kết quả lần đầu
    else key đang xử lý
        I-->>API: PROCESSING
        API-->>C: 409 DUPLICATE_REQUEST
    else key mới
        API->>S: transfer(...)
        S->>S: kiểm tra PIN, số tiền, người nhận (chưa khóa gì)
        S->>DB: BEGIN
        S->>DB: SELECT ... FOR UPDATE hai ví, theo id tăng dần
        S->>S: kiểm tra trạng thái ví, số dư
        S->>DB: INSERT transactions (SUCCESS)
        S->>DB: tính tổng đã chuyển trong ngày, kiểm tra hạn mức
        S->>DB: INSERT 2 dòng ledger_entries
        S->>DB: UPDATE balance hai ví
        S->>DB: INSERT outbox_events (TransferSucceeded)
        S->>DB: COMMIT
        S-->>API: kết quả
        API->>I: complete(key, response)
        API-->>C: 201 Created
    end
```

Các điểm quan trọng:

- **Kiểm tra rẻ trước, khóa sau.** PIN, số tiền, tự chuyển cho mình được kiểm tra trước khi mở khóa, để không giữ khóa lâu.
- **Kiểm tra số dư và hạn mức sau khi khóa.** Kiểm tra trước khi khóa là sai, vì giữa lúc đọc và lúc ghi có thể có request khác chen vào.
- **Hạn mức ngày tính sau khi INSERT.** Tổng trong ngày đã gồm giao dịch đang tạo, và ngày lấy theo `created_at` của chính giao dịch đó, nên không lệch ngày khi chuyển lúc nửa đêm. Vượt hạn mức thì rollback toàn bộ.
- **Thứ tự khóa cố định.** Luôn khóa ví có id nhỏ hơn trước. A chuyển B và B chuyển A cùng lúc vẫn không deadlock (ADR 0003).
- **Timeout khóa.** `lock_timeout = '3s'` của PostgreSQL áp dụng cho mọi connection, nên cũng có tác dụng với callback nạp tiền và kiểm tra PIN. Hết thời gian chờ, hoặc PostgreSQL phát hiện deadlock, thì trả lỗi tạm thời (503, `SERVICE_BUSY`) thay vì treo request.
- **Không lấy được kết nối database.** Request chờ tối đa 5 giây (`connection-timeout`), rồi trả 503 `SERVICE_BUSY`. Mặc định là 30 giây, khiến mọi người dùng bị treo khi PostgreSQL sập. Phải dài hơn `lock_timeout`, nếu không một ví bị khóa lâu cũng làm request khác lỗi theo.
- **Trùng key cùng lúc.** Request thứ hai chờ khóa ví, rồi có thể thấy số dư không đủ vì request đầu đã chuyển hết tiền. Vì vậy khi transaction thất bại, service tìm giao dịch đã có theo key trước khi trả lỗi.
- **Admin khóa ví trong lúc đang chuyển tiền.** Cả hai đều khóa dòng ví trước. Ai đến trước thì xong trước: lệnh chuyển đang chạy hoàn tất rồi ví mới bị khóa, lệnh đến sau thấy ví đã khóa và bị từ chối.
- **Ví bị khóa.** `POST /transfers` trả `WALLET_LOCKED` cho cả ví gửi và ví nhận (US-08), còn tra cứu người nhận trả `RECIPIENT_NOT_FOUND`.
- **Lỗi trong transaction.** Mọi exception làm rollback toàn bộ. Không có trạng thái nửa vời: hoặc đủ giao dịch, ledger, số dư, outbox, hoặc không có gì.
- **Sự kiện.** `TransferSucceeded` và `TopupSucceeded` chỉ chứa id của người dùng, không chứa email, số điện thoại hay tên. Bên nhận tự tra khi cần. Không ghi được sự kiện thì tiền cũng không chuyển.
- **Khi có lỗi.** Mọi request lỗi đều không trừ tiền, nên key trong Redis bị xóa để client gửi lại được (xem mục 5).

## 4. Luồng nạp tiền

```mermaid
sequenceDiagram
    autonumber
    participant C as Client
    participant P as PaymentService
    participant DB as PostgreSQL
    participant G as Cổng thanh toán

    C->>P: POST /topups (Idempotency-Key, amount)
    P->>DB: INSERT transactions (PENDING), payment_orders (CREATED)
    P-->>C: 201 + paymentUrl
    C->>G: mở paymentUrl, thanh toán
    G->>P: POST /payments/mock-gateway/callback (có chữ ký)
    P->>P: kiểm tra chữ ký, số tiền khớp
    P->>DB: BEGIN, SELECT payment_orders FOR UPDATE
    alt đơn đang CREATED và callback báo thành công
        P->>DB: payment_orders PAID, transactions SUCCESS
        P->>DB: khóa ví người dùng, cộng tiền, 2 dòng ledger, outbox
    else đơn đã PAID, FAILED hoặc EXPIRED
        P->>P: bỏ qua (callback lặp lại)
    end
    P->>DB: COMMIT
    P-->>G: 200 OK
```

- `paymentUrl` được tạo **trước** khi mở DB transaction, vì cổng thanh toán thật có thể cần gọi qua mạng. DB transaction chỉ bao hai lệnh INSERT.
- Callback có thể đến nhiều lần hoặc đến muộn. Khóa dòng `payment_orders` rồi kiểm tra trạng thái giúp chỉ cộng tiền đúng một lần.
- Kiểm tra chữ ký trước mọi bước khác (so sánh constant-time bằng `MessageDigest.isEqual`), nên callback giả không dò được đơn có tồn tại hay không. Số tiền được kiểm tra sau khi khóa đơn.
- Thứ tự khóa: `payment_orders` trước, ví người dùng sau.
- Callback đến khi đơn vẫn `CREATED` nhưng đã quá `expires_at`: đơn thành `EXPIRED`, giao dịch `FAILED` (`PAYMENT_EXPIRED`), không cộng tiền. Kết quả không phụ thuộc job hết hạn đã chạy hay chưa.
- Đã thanh toán nhưng ví bị khóa sau khi tạo đơn (BR-08): đơn `PAID`, giao dịch `FAILED` (`WALLET_LOCKED`), không cộng tiền.
- Nếu cổng báo thanh toán thành công mà rơi vào một trong hai trường hợp trên, ứng dụng ghi log WARN để hoàn tiền thủ công (hoàn tiền tự động nằm ngoài phạm vi).
- Luôn trả 200 cho callback hợp lệ, kể cả khi bỏ qua, để cổng thanh toán không gửi lại mãi.
- Ví hệ thống `SYSTEM_TOPUP` chỉ được ghi dòng ledger, không bị khóa (ADR 0005).
- Job chạy mỗi phút chuyển các đơn `CREATED` đã quá `expires_at` sang `EXPIRED`, giao dịch tương ứng sang `FAILED`. Mỗi đơn có transaction riêng và dùng cùng khóa dòng với callback, nên một đơn lỗi không chặn các đơn khác, và job với callback đến cùng lúc chỉ cho một kết quả.
- Callback báo thành công đến sau khi job đã đóng đơn: không cộng tiền, nhưng `provider_ref` và `raw_callback` vẫn được lưu và log WARN, để tìm được khoản cần hoàn.

**Cổng thanh toán giả lập (MOCK)** là một controller trong chính ứng dụng, chỉ bật ở profile `local` và `demo`:

- `GET /mock-gateway/pay/{orderId}` hiện trang có nút "Thanh toán thành công" và "Thất bại".
- Bấm nút thì server của trang (không phải trình duyệt) gọi callback qua HTTP với chữ ký `HMAC-SHA256(secret, orderId|providerRef|amount|status)`, giống cách VNPay và MoMo ký.
- Nhờ dùng cùng giao thức, sau này thay bằng sandbox thật chỉ cần viết thêm một class implement `PaymentGateway`.
- Toàn bộ code riêng của cổng giả lập, kể cả endpoint callback và bước kiểm tra chữ ký, nằm trong package `payment.mock`. Phần xử lý kết quả dùng chung cho mọi cổng nằm ở `PaymentCallbackService`. Nếu chạy `prod` mà không có `demo` (và chưa có cổng thật), ứng dụng không có bean `PaymentGateway` nên không khởi động.

## 5. Idempotency

Áp dụng cho `POST /topups` và `POST /transfers`.

| Bước | Hành động |
| --- | --- |
| 1 | Đọc header `Idempotency-Key` (UUID). Thiếu thì trả 400 `IDEMPOTENCY_KEY_REQUIRED` |
| 2 | Tính `requestHash = SHA-256(nội dung request đã chuẩn hóa)`, bỏ trường `pin` ra khỏi phép băm |
| 3 | `SET idem:{userId}:{key} {"status":"PROCESSING","hash":...,"owner":...} NX GET PX 60000`: giữ key hoặc đọc giá trị đã có, trong một lệnh. `owner` là mã ngẫu nhiên của request. TTL ngắn để nếu app sập giữa chừng, key không bị kẹt ở `PROCESSING` cả ngày |
| 4 | Set thành công: xử lý request. Xong thì ghi `{"status":"DONE","hash":...,"body":...}` trong 24 giờ, chỉ khi key vẫn còn là của request này (so `owner` bằng Lua script). Không lưu HTTP status vì cả hai endpoint luôn trả 201 |
| 5 | Key đã có giá trị: hash khác thì 422 `IDEMPOTENCY_KEY_REUSED`. `PROCESSING` thì 409 `DUPLICATE_REQUEST`. `DONE` thì trả lại `body` đã lưu |
| 6 | Chỉ lưu `DONE` khi thành công (2xx). Gặp lỗi bất kỳ (4xx hoặc 5xx) thì xóa key, để người dùng sửa lỗi (nhập lại PIN, nạp thêm tiền) rồi gửi lại với cùng key. Không có rủi ro trừ tiền hai lần vì request lỗi không trừ tiền |

**Redis sập.** Request vẫn được xử lý, không báo lỗi (ADR 0007). Lệnh Redis chờ tối đa 1 giây.

Lớp bảo vệ thứ hai: `UNIQUE (created_by, idempotency_key)` trên `transactions`. Nếu Redis mất dữ liệu, hoặc app sập sau khi commit nhưng trước khi kịp ghi `DONE`, lần gửi lại sẽ vi phạm ràng buộc này. Khi đó service đọc giao dịch đã có theo `(created_by, idempotency_key)` và trả lại nó, thay vì báo lỗi.

Phía frontend: tạo `Idempotency-Key` khi người dùng xác nhận người nhận, số tiền và ghi chú. Giữ nguyên key khi bấm lại, nhập lại PIN, hoặc quay lại rồi xác nhận đúng nội dung cũ. Đổi nội dung thì tạo key mới. Khi chưa rõ kết quả (mất mạng, 409 `DUPLICATE_REQUEST`, lỗi 500), màn hình chỉ cho thử lại, không cho sửa thông tin, vì giao dịch có thể đã thành công.

## 6. Bảo mật

| Chủ đề | Thiết kế |
| --- | --- |
| Xác thực | JWT access token (15 phút, ký HS256 bằng secret từ biến môi trường). Refresh token ngẫu nhiên 256 bit, lưu hash trong `refresh_tokens`, dùng một lần (xoay vòng) |
| Phân quyền | Role `CUSTOMER`, `ADMIN`. `/api/v1/admin/**` chỉ cho `ADMIN`. Dữ liệu luôn lọc theo `userId` lấy từ token, không bao giờ lấy từ request |
| Mật khẩu | BCrypt (cost 10) |
| PIN | HMAC-SHA256 với khóa bí mật nằm ngoài database (`PIN_KEY`), rồi BCrypt cost 8 (ADR 0010). Hash cũ được thay khi người dùng nhập đúng PIN. Lần sai thứ 5 liên tiếp trả `PIN_LOCKED` và khóa 15 phút (BR-06). Đổi PIN và chuyển tiền dùng chung bộ đếm. Dòng `users` được khóa trước khi so PIN, nên nhiều request song song không thử được quá 5 lần. Bộ đếm được commit dù request trả lỗi. Trong lúc khóa không so PIN nữa, PIN đúng cũng bị từ chối |
| Rate limit | Bucket4j trên Redis (ADR 0008): đăng nhập 5/phút và đăng ký 5/phút mỗi IP, chuyển tiền 10/phút và tra người nhận 20/phút mỗi người dùng. Kiểm tra trước khi đọc body. Vượt thì 429 `RATE_LIMITED` kèm header `Retry-After`. Redis sập thì cho qua. IP lấy từ `X-Forwarded-For` chỉ khi request đến từ reverse proxy |
| Callback | Chỉ chấp nhận khi chữ ký HMAC hợp lệ và số tiền khớp `payment_orders.amount` |
| Token ở frontend | Chỉ giữ trong bộ nhớ của trang, không ghi `localStorage`, `sessionStorage` hay cookie, nên tải lại trang là phải đăng nhập lại. Gặp 401 thì tự refresh một lần rồi gửi lại request. Các request cùng gặp 401 dùng chung một lần refresh, vì dùng lại refresh token cũ sẽ bị coi là bị đánh cắp |
| CORS | Chỉ cho domain của frontend |
| Header | API gửi `Content-Security-Policy`, `Referrer-Policy`, `X-Content-Type-Options`, `X-Frame-Options`, `Cache-Control: no-store`, và HSTS khi chạy HTTPS. Header của frontend do Caddy thêm (tuần 11) |
| Log | Không ghi mật khẩu, PIN, token, nội dung header `Authorization`. Kiểm chứng bằng `SecretsInLogsTests` |
| Audit | Ghi `audit_logs` khi đăng nhập (thành công và thất bại), đặt PIN, đổi PIN, PIN bị khóa, khóa/mở ví (admin nào, ví nào, lý do), kèm IP và trình duyệt. Request bị chặn bởi rate limit không được ghi |

## 7. Xử lý lỗi

Mọi lỗi trả về theo chuẩn Problem Details (RFC 9457), Content-Type `application/problem+json`, có thêm `code` và `traceId`:

```json
{
  "type": "https://wallet.example.com/errors/insufficient-balance",
  "title": "Insufficient balance",
  "status": 422,
  "detail": "Số dư không đủ để thực hiện giao dịch",
  "instance": "/api/v1/transfers",
  "code": "INSUFFICIENT_BALANCE",
  "traceId": "6f1c2a9b8e7d4c3b"
}
```

| Mã lỗi | HTTP |
| --- | --- |
| `VALIDATION_ERROR`, `IDEMPOTENCY_KEY_REQUIRED`, `INVALID_SIGNATURE`, `AMOUNT_MISMATCH` | 400 |
| `INVALID_CREDENTIALS`, `INVALID_TOKEN` | 401 |
| `INVALID_PIN`, `PIN_LOCKED`, `PIN_NOT_SET`, `WALLET_LOCKED`, `ACCESS_DENIED` | 403 |
| `RECIPIENT_NOT_FOUND`, `TRANSACTION_NOT_FOUND`, `WALLET_NOT_FOUND`, `PAYMENT_ORDER_NOT_FOUND` | 404 |
| `EMAIL_ALREADY_EXISTS`, `PHONE_ALREADY_EXISTS`, `DUPLICATE_REQUEST` | 409 |
| `INSUFFICIENT_BALANCE`, `DAILY_LIMIT_EXCEEDED`, `AMOUNT_OUT_OF_RANGE`, `SELF_TRANSFER_NOT_ALLOWED`, `IDEMPOTENCY_KEY_REUSED` | 422 |
| `RATE_LIMITED` | 429 |
| `INTERNAL_ERROR` | 500 |
| `SERVICE_BUSY` | 503 |

Lỗi HTTP chung do Spring tự sinh (405, 415, JSON không đọc được...) giữ nguyên status. Lỗi 400 dùng `code` là `VALIDATION_ERROR`, các status khác dùng tên HTTP status, ví dụ `METHOD_NOT_ALLOWED`.

`ErrorCodeDocumentationTests` kiểm tra bảng trên và bảng trong `SPEC.md` khớp với enum `ErrorCode`, gồm cả HTTP status.

Một `@RestControllerAdvice` duy nhất trong `common` map exception sang bảng trên. Exception nghiệp vụ kế thừa một lớp `BusinessException` mang sẵn `ErrorCode`.

## 8. Logging và quan sát

- Trên môi trường `prod`, log là JSON (structured logging của Spring Boot), mỗi dòng có `traceId`, và `userId` nếu đã đăng nhập. Máy local vẫn dùng log chữ cho dễ đọc. Đổi định dạng bằng biến `LOG_FORMAT`.
- Header `X-Trace-Id` trả về trong mọi response để tra log khi người dùng báo lỗi.
- Metrics qua Micrometer, xuất `/actuator/prometheus`. Trên `prod`, Actuator chạy ở cổng riêng 8081; cổng này không mở ra ngoài và Caddy không biết nó.
- Không gắn id, email, số điện thoại vào label của metrics: mỗi giá trị mới là một chuỗi dữ liệu mới, và metrics không phải chỗ để lưu dữ liệu cá nhân.

| Metric nghiệp vụ | Ý nghĩa |
| --- | --- |
| `wallet_transfers_total{result}` | Giao dịch chuyển tiền: `SUCCESS`, mã lỗi, hoặc `ERROR` cho lỗi không lường trước. Request lặp lại không được đếm lần nữa |
| `wallet_transfer_amount_sum` | Tổng tiền đã chuyển thành công (VND) |
| `wallet_topups_total{result}` | Lệnh nạp đã kết thúc: `SUCCESS` hoặc lý do lỗi |
| `wallet_audit_events_total{action}` | Số dòng audit log theo hành động, ví dụ `LOGIN_FAILED`, `PIN_LOCKED`, `REFRESH_TOKEN_REUSED` |
| `wallet_outbox_events{status}` | Sự kiện đang chờ (`NEW`) và đã bỏ cuộc (`FAILED`) |
| `wallet_outbox_oldest_waiting_seconds` | Sự kiện cũ nhất đã chờ bao lâu. Bình thường chỉ vài giây |
| `wallet_emails_total{result}` | Số lần gửi email: `SENT`, `FAILED` |
| `wallet_reconciliation_mismatches` | Số sai lệch của lần đối soát gần nhất. Sau khi khởi động lại là 0 cho tới lần chạy kế tiếp |

Chỉ đếm sau khi transaction đã commit, nên số liệu không tính việc đã rollback.

**Giám sát và cảnh báo.** Prometheus đọc metrics mỗi 15 giây, giữ tối đa 30 ngày hoặc 1 GB. Grafana có một dashboard, xem ở `/grafana/`, có đăng nhập. Luật cảnh báo nằm ở `deploy/monitoring/prometheus/alerts.yml`, có test đi kèm; danh sách ở [`deploy/README.md`](../deploy/README.md). Alertmanager gộp các cảnh báo cùng loại rồi gửi Telegram; mức `critical` nhắc lại mỗi giờ, mức `warning` nhắc lại mỗi 12 giờ. Backend sập thì chỉ gửi cảnh báo đó, không gửi các cảnh báo còn lại. Tất cả chạy trên cùng một máy, nên cả máy sập thì không ai được báo.

**Health check.** Deploy dùng `/actuator/health/readiness`: báo lỗi khi mất PostgreSQL, vì lúc đó không làm được gì. Không xét Redis, vì chuyển tiền vẫn chạy khi Redis sập (ADR 0007).

## 9. Job nền

| Job | Lịch | Việc làm |
| --- | --- | --- |
| Outbox relay | Mỗi 2 giây | Lấy tối đa 100 sự kiện `NEW` bằng `FOR UPDATE SKIP LOCKED`, gửi RabbitMQ, đánh dấu `SENT` khi RabbitMQ xác nhận **và** có queue nhận. RabbitMQ sập thì sự kiện chờ, không bị tính là lỗi |
| Hết hạn lệnh nạp | Mỗi phút | `payment_orders` quá `expires_at` thành `EXPIRED`, giao dịch thành `FAILED` |
| Đối soát | 02:00 hằng ngày (giờ Việt Nam) | So `balance` với tổng ledger mỗi ví, kiểm tra tổng từng giao dịch và tổng toàn hệ thống bằng 0, tính lại số dư ví hệ thống. Sai lệch ghi log `ERROR` kèm id (tối đa 100 dòng mỗi loại), không tự sửa số dư khách hàng |
| Dọn audit log | 03:00 hằng ngày (giờ Việt Nam) | Xóa dòng `audit_logs` cũ hơn 12 tháng (ADR 0009) |

**RabbitMQ.** Mọi sự kiện gửi vào topic exchange `wallet.events`, routing key là loại sự kiện. Mỗi bên nhận tự tạo queue và bind vào loại nó cần, nên bên gửi không cần biết ai nhận. Queue `notification.money-received` nhận `TransferSucceeded` và `TopupSucceeded`; message không xử lý được chuyển sang `notification.money-received.dead`. RabbitMQ và mail server sập không ảnh hưởng API, nên `/actuator/health` không xét hai phần này.

**Gửi email.** Một transaction: ghi event id vào `processed_events`, gửi email, rồi commit. Sự kiện đến lần hai không ghi được nữa nên bị bỏ qua. Gửi lỗi thì rollback, thử lại sau 2, 10 và 50 giây, rồi chuyển message sang queue `.dead`. Chỉ khi app sập đúng lúc giữa gửi email và commit thì email mới bị gửi hai lần; làm theo thứ tự ngược lại thì có thể mất email.

Tắt mọi job bằng `app.jobs.enabled=false` (test dùng cách này và tự gọi job).

Ứng dụng chạy một instance nên `@Scheduled` là đủ. Khi chạy nhiều instance thì thêm ShedLock để mỗi job chỉ chạy ở một nơi.

## 10. Triển khai

```mermaid
flowchart LR
    dev[Push / merge vào main] --> ci[GitHub Actions<br/>build, test, quét]
    ci --> img[Docker image<br/>GitHub Container Registry]
    img --> vps[VPS<br/>docker compose pull + up]
    vps --> health{/actuator/health}
    health -->|UP| done[Xong]
    health -->|DOWN| rollback[Quay về image trước]
```

Trên VPS, `deploy/compose.yaml` gồm: `caddy` (kèm sẵn file tĩnh của frontend), `backend`, `postgres`, `redis`, `rabbitmq`, `mailpit`, `prometheus`, `alertmanager`, `grafana`. Chỉ `caddy` mở cổng 80 và 443 ra ngoài. Cách chạy: [`deploy/README.md`](../deploy/README.md).

- `caddy` và `backend` ở mạng `web`. PostgreSQL, Redis và RabbitMQ ở mạng `data`, là mạng nội bộ: không vào được từ ngoài, và cũng không gọi ra ngoài được.
- Prometheus và Alertmanager không có đăng nhập, nên ở mạng nội bộ `monitoring`, chỉ Grafana và backend cùng mạng này. Alertmanager ở thêm mạng `web` để gọi được Telegram. Vì vậy `caddy` và `mailpit` cũng thấy Alertmanager, nhưng `caddy` không chuyển request nào tới đó.
- Container không chạy bằng quyền root (trừ lúc PostgreSQL, Redis, RabbitMQ khởi động), file hệ thống của `caddy` và `backend` chỉ đọc, và mọi container đều có giới hạn RAM.
- Bản demo **không gửi email thật**. Địa chỉ email chưa được xác minh, nên ai cũng có thể đăng ký bằng email của người khác và dùng app để gửi thư rác. Mọi email vào Mailpit, xem ở `/mail/`, có mật khẩu.
- CI dựng cả hệ thống này và kiểm tra từ bên ngoài bằng `deploy/smoke_test.py` trước mỗi lần merge.

| Môi trường | Spring profile | Ghi chú |
| --- | --- | --- |
| Máy local | `local` | docker-compose chỉ chạy hạ tầng, backend chạy trong IDE. Bật cổng thanh toán giả lập, Mailpit |
| CI | `test` | Testcontainers dựng PostgreSQL, Redis, RabbitMQ |
| VPS | `prod` | Secrets qua biến môi trường. Cổng giả lập bật bằng profile `demo` (`prod,demo`) để người xem thử được, cần thêm biến `MOCK_GATEWAY_BASE_URL` và `MOCK_GATEWAY_SECRET`. Email vào Mailpit |

## 11. Đáp ứng yêu cầu phi chức năng

| NFR | Thiết kế đáp ứng |
| --- | --- |
| NFR-1 Số dư đúng khi đồng thời | Pessimistic lock theo thứ tự, `CHECK (balance >= 0)`. Kiểm chứng bằng `ParallelTransfersTests` |
| NFR-2 Không trừ hai lần | Idempotency trên Redis, `UNIQUE (created_by, idempotency_key)` |
| NFR-3, NFR-4 Hiệu năng | Transaction ngắn, kiểm tra rẻ trước khi khóa, index theo ví và thời gian |
| NFR-5, NFR-6 Bảo mật | BCrypt, JWT, lọc dữ liệu theo `userId` từ token. Kiểm chứng bằng `CrossAccessTests` trên mọi endpoint |
| NFR-7 Truy vết | Sổ cái ghi sổ kép chỉ INSERT, job đối soát |
| NFR-8 Vận hành | Actuator, Prometheus, log JSON có `traceId` |
