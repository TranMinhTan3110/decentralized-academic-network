# DeDocu — Tổng Hợp Toàn Bộ Lệnh Chạy & Demo Báo Cáo (PowerShell)

> **Lưu ý:** Tất cả lệnh dưới đây viết chuẩn cho **Windows PowerShell 5.1** (dùng dấu `;`, dùng `.\mvnw.cmd` thay cho `mvn`). Chỉ cần copy-paste nguyên dòng vào Terminal là chạy.

---

## 1. Khởi Động Hệ Thống Local (4 Services: 3 BE + 1 FE)

### Bước 0: Bật Hạ Tầng Docker (PostgreSQL, Redis, Kafka, MinIO...)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\infrastructure; docker compose up -d postgres-user postgres-document postgres-recommendation redis kafka minio
```

### 1.1. Chạy `user-service` (Java 21 — Port `8081`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\user-service; .\mvnw.cmd spring-boot:run
```

### 1.2. Chạy `document-service` (Java 21 — Port `8082`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\document-service; .\mvnw.cmd spring-boot:run
```

### 1.3. Chạy `recommendation-service` (Python FastAPI — Port `8000`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service; python -m uvicorn app.main:app --host 0.0.0.0 --port 8000 --reload
```

### 1.4. Chạy `frontend` (React 19 + Vite — Port `5173`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\frontend; npm run dev
```

*(Hoặc nếu demo trực tiếp trên môi trường **Staging** đã deploy sẵn — không cần bật local):*
- Frontend Staging: `https://dedocu-dev.vercel.app`
- User API: `https://dedocu.duckdns.org/user`
- Document API: `https://dedocu.duckdns.org/doc`
- Recommendation/AI API: `https://dedocu.duckdns.org/recom`

---

## 2. Chạy Unit Test (Toàn Bộ & Từng File Lẻ)

### 2.1. `user-service` (128 tests — JaCoCo: 95.74% Instruction / 98.41% Line)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\user-service; .\mvnw.cmd clean test
```
Chạy riêng 1 file test (ví dụ `AuthServiceImplTest`):
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\user-service; .\mvnw.cmd test -Dtest=AuthServiceImplTest
```

### 2.2. `document-service` (260 tests — JaCoCo: >91% Instruction / >93% Line)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\document-service; .\mvnw.cmd clean test
```
Chạy riêng 1 file test (ví dụ `DocumentServiceImplTest`):
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\document-service; .\mvnw.cmd test -Dtest=DocumentServiceImplTest
```

### 2.3. `recommendation-service` (78 Pure Unit Tests — 91.16% Coverage, không cần Docker)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service; python -m pytest tests/unit/ --ignore=tests/unit/test_comprehensive_coverage.py --cov=app --cov-report=term --cov-report=html
```
Chạy riêng 1 file test (ví dụ `test_content_validator.py`):
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service; python -m pytest tests/unit/test_content_validator.py -v --no-cov
```

### 2.4. `frontend` (70 test files / 372 tests — Vitest + React Testing Library)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\frontend; npm run test
```
Chạy riêng 1 file test:
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\frontend; npx vitest run src/pages/LoginPage.test.tsx
```

---

## 3. Chạy Integration Test (IT)

> **Lưu ý:** Integration Test Backend cần PostgreSQL đang chạy (bật Docker ở Mục 1 trước).

### 3.1. `user-service` (`UserSecurityIT` trong `src/integrationTest`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\user-service; .\mvnw.cmd verify -DskipUnitTests
```

### 3.2. `document-service` (`DocumentFlowIT`, `AdminModerationFlowIT`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\document-service; .\mvnw.cmd test -Dtest="*IT"
```

### 3.3. `recommendation-service` (API & Integration Tests — cần Postgres)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service; python -m pytest tests/integration/ tests/api/ -v --no-cov
```

### 3.4. `frontend` (2 luồng Integration Test: `AdminRbacFlow`, `AdminModerationFlow`)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\frontend; npx vitest run src/test/integration/
```

---

## 4. Mở Báo Cáo Độ Phủ (JaCoCo / htmlcov) & Allure Report

### 4.1. Mở cùng lúc 3 báo cáo Coverage HTML trên Chrome (Siêu nhanh khi demo!)
```powershell
start d:\Project_Java\Java_Project\decentralized-academic-network\services\user-service\target\site\jacoco\index.html; start d:\Project_Java\Java_Project\decentralized-academic-network\services\document-service\target\site\jacoco\index.html; start d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service\htmlcov\index.html
```

### 4.2. Mở nhanh Dashboard Allure Report (`recommendation-service` — 78/78 Passed)
```powershell
start d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service\allure-report\index.html
```

### 4.3. Chạy lại Unit Test + cập nhật mới Allure Report
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\services\recommendation-service; python -m pytest tests/unit/ --ignore=tests/unit/test_comprehensive_coverage.py --alluredir=allure-results --clean-alluredir; npx -y allure-commandline generate allure-results -o allure-report --clean --single-file; start allure-report\index.html
```

---

## 5. Chạy API Test (Newman CLI / Postman — Trên Staging)

### 5.1. `user-service` (42 requests / 77 assertions PASS)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\postman; newman run user-service.postman_collection.json -e staging.postman_environment.json
```

### 5.2. `document-service` (39 requests / 52 assertions PASS)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\postman; newman run document-service.postman_collection.json -e staging.postman_environment.json
```

### 5.3. `recommendation-service` (38 requests / 76 assertions PASS)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\postman; newman run recommendation-service.postman_collection.json -e staging.postman_environment.json
```

### 5.4. Mở file Excel báo cáo API Test (`user-service`)
```powershell
start d:\Project_Java\Java_Project\decentralized-academic-network\postman\Test_cases_User_Service.xlsx
```

---

## 6. Chạy Automation Test E2E (Selenium — Chạy Trên Staging)

### 6.1. Chạy nhanh 1 kịch bản Java Selenium (Khuyên dùng lúc demo — ~20 giây, hiện Chrome)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\e2e-tests; .\mvnw.cmd test -Dtest=Auth01LoginE2ETest -DbaseUrl="https://dedocu-dev.vercel.app" -Dheadless=false
```

### 6.2. Chạy toàn bộ bộ Java Selenium (7 suites / 23 tests)
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\e2e-tests; .\mvnw.cmd test -DexcludedGroups=local-db -DbaseUrl="https://dedocu-dev.vercel.app" -Dheadless=false
```
*(Đổi `-Dheadless=false` thành `-Dheadless=true` nếu muốn chạy ẩn không bật cửa sổ Chrome.)*

### 6.3. Chạy bộ Python Selenium (7 suites / 17 tests) + Xuất & Mở Báo Cáo HTML
```powershell
cd d:\Project_Java\Java_Project\decentralized-academic-network\e2e-tests\python; python -m pytest scenarios/ -v --html=report.html --self-contained-html; start report.html
```
