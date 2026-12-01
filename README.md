# Elevata Marketplace

A modular monolith e-commerce platform built with **Java 25**, **Spring Boot 4.1.1**, and **Spring Modulith 2.1.1**.

The platform provides a multi-vendor marketplace architecture supporting customers, sellers, delivery partners, and administrators. It features passwordless email-OTP authentication with BCrypt hashing, distributed Redis/Bucket4j rate limiting, seller product and inventory management, event-driven catalog and stock synchronization, customer shopping carts with dynamic stock verification and single/bulk checkout, default address management, and full order lifecycle orchestration (placement, tracking, cancellation, and automated stock replenishment).

---

## Tech Stack

* **Language & Runtime:** Java 25
* **Framework:** Spring Boot 4.1.1
* **Modularity Engine:** Spring Modulith 2.1.1 (`core`, `jpa`, `observability`, `actuator`, `test`)
* **Security & Auth:** Spring Security, BCrypt (`BCryptPasswordEncoder`), JJWT 0.13.0 (Stateless JWT + Refresh Token Rotation with HttpOnly Cookies)
* **Rate Limiting & Caching:** Spring Data Redis 4.2.0 (Lettuce), Bucket4j 8.19.0 (`bucket4j_jdk17-core`, `bucket4j_jdk17-lettuce`)
* **Persistence & Database:** Spring Data JPA, Hibernate (Dynamic Insert, JPA Auditing), MySQL
* **Messaging & Events:** Spring Modulith Application Events & `@ApplicationModuleListener`
* **Email & Notifications:** Spring Boot Starter Mail (JavaMailSender)
* **Validation & Null Safety:** Bean Validation (Hibernate Validator), JSpecify (`@NullMarked`), Custom Validators (`@ValidEmail`, `@ValidZipcode`, `@ValidPhoneNumber`)
* **Testing:** JUnit 5, Mockito, Spring Modulith Test (`@ApplicationModuleTest`)

---

## Architectural Principles

The application adheres to **Spring Modulith** architectural design patterns:

1. **Encapsulation & Boundary Enforcement:**
   * Each business capability is modeled as an independent domain module inside `com.elevata.marketplace.<module>`.
   * Public APIs (Service interfaces, DTOs, domain event records) reside at the module root package.
   * Internal implementation details (JPA entities, repositories, internal service implementations, and web controllers) reside in package-private `domain`, `internal`, `eventhandler`, or `web` subpackages and are strictly inaccessible to other modules.
2. **Database Autonomy:**
   * Modules do **not** share database foreign key constraints or perform cross-module SQL joins.
   * Cross-domain references use logical identifiers (`productId`, `sellerId`, `catalogId`, `cartId`, `addressId`, `appUserId`).
3. **Decoupled Inter-Module Communication:**
   * **Synchronous:** Direct invocations of public module interfaces (e.g., `OrderService` calling `AddressService` and `CatalogService`).
   * **Asynchronous Events:** Loose coupling via domain events using `@ApplicationModuleListener`:
     * `StockResponse`: Emitted by `stock` on inventory batch creation; consumed by `catalogs` to create catalog entries.
     * `ReduceStock`: Emitted by `orders` on order placement; consumed by `stock` to deduct inventory.
     * `AddStock`: Emitted by `orders` on order cancellation; consumed by `stock` to replenish inventory.
     * `CatalogUpdate`: Emitted by `stock` on unit changes; consumed by `catalogs` to sync available units and statuses (`AVAILABLE`, `OUT_OF_STOCK`).
     * `VerifyCartStock`: Emitted by `catalogs` to notify `carts` to dynamically update active carts' `inStock` status.
     * `CartOrderRequest` & `BulkCartOrderRequest`: Emitted by `carts` to trigger order placement in `orders`.
     * `AddAppUser`: Consumed by `user` for asynchronous user onboarding.
4. **Architectural Verification:**
   * Modularity rules, cycle detection, and dependency boundaries are verified in unit tests via `ApplicationModules.of(MarketplaceApplication.class).verify()`.

---

## Modules Overview

| Module | Type | Responsibility | Key Entities / Records | Dependencies |
| :--- | :--- | :--- | :--- | :--- |
| `commons` | `OPEN` | Shared cross-cutting components, base auditing entity, mail service, and centralized exception handling. | `AuditableEntity`, `EmailService`, `ErrorResponse`, `OutOfStockException` | None |
| `validations` | Standard | Custom constraint annotations and validators (Indian phone numbers, postal zipcodes, email formats). | `@ValidPhoneNumber`, `@ValidZipcode`, `@ValidEmail` | None |
| `security` | Standard | Stateless JWT authentication, security filter chain, BCrypt encoder, current user resolution, rate-limit identity bridge, and JPA auditing bridge. | `SecurityConfig`, `JwtProvider`, `CurrentUser`, `SecurityContextIdentityResolver`, `SecurityAuditorAware` | `user`, `ratelimit` |
| `ratelimit` | Standard | Distributed token-bucket rate limiting backed by Redis & Bucket4j; supports per-user, per-IP (IPv4 & IPv6 `/64`), and path-specific rules. | `AuthenticatedIdentityResolver`, `RateLimitFilter`, `RateLimitService`, `RateLimitProperties`, `ClientIp` | `commons` |
| `user` | Standard | User identity, profile management, and role authorization (`CUSTOMER`, `SELLER`, `DELIVERY_PARTNER`, `ADMIN`). | `AppUser`, `AppUserService`, `AddAppUser` | `commons`, `validations` |
| `auth` | Standard | Passwordless email OTP authentication with BCrypt hashing, session expiration, token rotation, and cookie sessions. | `Otp`, `RefreshToken`, `AuthService`, `OtpService` | `user`, `security`, `commons`, `validations` |
| `product` | Standard | Seller product definitions, catalog metadata, and status lifecycle (`AVAILABLE`, `UNAVAILABLE`). | `Product`, `ProductService`, `ProductResponse` | `commons`, `security` |
| `stock` | Standard | Seller inventory and batch management, price tracking, manufacturing/expiry dates, and stock adjustment listeners. | `Stock`, `StockService`, `StockResponse`, `AddStock`, `ReduceStock`, `CatalogUpdate` | `commons`, `security` |
| `catalogs` | Standard | Aggregated customer-facing storefront catalog; synchronized from stock events and broadcasts cart stock verification. | `Catalog`, `CatalogService`, `CatalogResponse`, `CatalogOrderResponse`, `VerifyCartStock` | `product`, `stock`, `commons` |
| `carts` | Standard | Customer shopping carts, active stock status tracking, item removals, and single/bulk checkout triggers. | `Cart`, `CartService`, `CartRequest`, `CartResponse`, `CartOrderRequest`, `BulkCartOrderRequest` | `catalogs`, `stock`, `commons`, `security` |
| `address` | Standard | Customer shipping address book with default address management, ownership verification, and Indian postal validation. | `Address`, `AddressService`, `AddressResponse`, `AddressUpdateRequest` | `commons`, `validations`, `security` |
| `orders` | Standard | Order placement, cancellation with stock restock, active orders retrieval, and cart checkout listener. | `Order`, `OrderService`, `OrderRequest`, `OrderResponse`, `OrderStatus` | `catalogs`, `address`, `carts`, `stock`, `commons`, `security` |
| `test` | Standard | Application healthcheck and connectivity verification endpoint. | `TestController` (`GET /`) | None |

---

## Package Structure

```text
com.elevata.marketplace
├── MarketplaceApplication.java              # Main entrypoint (@SpringBootApplication)
│
├── commons/                                 # [OPEN Module] Cross-cutting utilities
│   ├── AuditableEntity.java                 # JPA MappedSuperclass for entity auditing
│   ├── EmailService.java                    # Transactional email sender interface
│   ├── ErrorResponse.java                   # Standard REST error format
│   ├── exceptions/                          # Global ControllerAdvice & exception handlers (OutOfStockException, etc.)
│   └── internal/                            # EmailServiceImpl
│
├── validations/                             # Custom bean validation constraints
│   ├── ValidEmail.java / ValidZipcode.java / ValidPhoneNumber.java
│   └── validators/                          # EmailValidator, ZipcodeValidator, PhoneNumberValidator
│
├── security/                                # Stateless authentication & authorization
│   ├── CurrentUser.java                     # Context helper to fetch authenticated appUserId
│   ├── JwtProvider.java                     # Access token generator and parser
│   ├── SecurityContextIdentityResolver.java # Implements AuthenticatedIdentityResolver for ratelimit
│   ├── config/SecurityConfig.java           # SecurityFilterChain, Actuator rules & PasswordEncoder (BCrypt)
│   └── internal/                            # JwtAuthenticationFilter, SecurityAuditorAware
│
├── ratelimit/                               # Distributed API rate limiting (Redis + Bucket4j)
│   ├── AuthenticatedIdentityResolver.java   # Public SPI to resolve caller identity
│   └── internal/                            # RateLimitFilter, RateLimitService, RateLimitConfig, RateLimitProperties, ClientIp
│
├── user/                                    # User accounts and profiles
│   ├── AppUserService.java                  # Public user management API
│   ├── AppUserRole.java                     # CUSTOMER, SELLER, DELIVERY_PARTNER, ADMIN
│   ├── eventhandler/                        # Listens to AddAppUser asynchronously
│   └── domain/                              # AppUser entity, AppUserRepository, AppUserServiceImpl
│
├── auth/                                    # Authentication & session orchestration
│   ├── AuthService.java                     # Public login, register, verify, refresh API
│   ├── domain/                              # Otp (BCrypt salted), RefreshToken, CookieService, OtpService
│   ├── web/OtpExceptionHandler.java         # Handles OtpNotFoundException & OtpSessionNotFoundException
│   └── web/controller/                      # AuthController (/auth/**), LogoutController (/api/logout)
│
├── product/                                 # Seller product definitions
│   ├── ProductService.java                  # Public product API
│   ├── ProductResponse.java                 # Public product DTO
│   ├── domain/                              # Product entity, ProductRepository, ProductServiceImpl
│   └── web/controller/ProductController     # /api/seller/product/**
│
├── stock/                                   # Seller stock & inventory tracking
│   ├── StockService.java                    # Public stock API
│   ├── StockResponse.java                   # Public stock event & response DTO
│   ├── AddStock.java / ReduceStock.java     # Domain event records for inventory mutations
│   ├── CatalogUpdate.java                   # Event emitted to synchronize catalog units & status
│   ├── eventhandler/StockEventHandler       # Listens to AddStock & ReduceStock
│   ├── domain/                              # Stock entity, StockRepository, StockServiceImpl
│   └── web/controller/StockController       # /api/seller/stock/**
│
├── catalogs/                                # Customer product storefront
│   ├── CatalogService.java                  # Public search, browsing, and order info API
│   ├── CatalogResponse.java                 # Public catalog DTO
│   ├── CatalogOrderResponse.java            # Public catalog order DTO
│   ├── VerifyCartStock.java                 # Event emitted to notify carts of remaining units
│   ├── eventhandler/CatalogEventHandler     # Listens to StockResponse & CatalogUpdate
│   ├── domain/                              # Catalog entity, CatalogRepository, CatalogServiceImpl
│   └── web/controller/CatalogController     # /api/customer/catalogs/**
│
├── carts/                                   # Customer shopping cart management
│   ├── CartService.java                     # Public cart management API
│   ├── CartRequest.java / CartResponse.java
│   ├── CartOrderRequest.java                # Event for single-cart checkout
│   ├── BulkCartOrderRequest.java            # Event for bulk cart checkout
│   ├── eventhandler/CartEventHandler        # Listens to VerifyCartStock to set inStock flag
│   ├── domain/                              # Cart entity (inStock), CartRepository, CartServiceImpl, CartStatus
│   └── web/controller/CartController        # /api/customer/cart/**
│
├── address/                                 # Customer delivery address book
│   ├── AddressService.java                  # Public address API (CRUD, ownership & default address)
│   ├── AddressResponse.java                 # Public address DTO
│   ├── domain/                              # Address entity (isDefault), AddressRepository, AddressServiceImpl
│   └── web/controller/AddressController     # /api/customer/address/**
│
├── orders/                                  # Customer checkout & order management
│   ├── OrderService.java                    # Public order API (save, cancel, cart checkout)
│   ├── OrderResponse.java                   # Public order DTO
│   ├── eventhandler/OrderEventHandler       # Listens to CartOrderRequest & BulkCartOrderRequest
│   ├── domain/                              # Order entity, OrderRepository, OrderServiceImpl, OrderStatus
│   └── web/controller/OrderController       # /api/customer/order/**
│
└── test/                                    # Health probe
    └── web/controller/TestController        # GET / -> "Application is running"
```

---

## Inter-Module Event Choreography

The application implements an end-to-end event chain connecting orders, stock, catalogs, and carts:

```mermaid
sequenceDiagram
    autonumber
    actor Customer
    participant Orders as orders
    participant Stock as stock
    participant Catalogs as catalogs
    participant Carts as carts

    Note over Customer,Orders: 1. Order Placement (Direct or Cart Checkout)
    Customer->>Orders: Place Order / Checkout
    Orders->>Orders: Save Order (PLACED)
    Orders-)Stock: Emit ReduceStock(stockId, units, sellerId)
    Stock->>Stock: Deduct stock & evaluate status (AVAILABLE/OUT_OF_STOCK)
    Stock-)Catalogs: Emit CatalogUpdate(sellerId, stockId, units, status)
    Catalogs->>Catalogs: Update catalog units & status
    Catalogs-)Carts: Emit VerifyCartStock(catalogId, remainingUnits)
    Carts->>Carts: Update active cart items (inStock = true/false)

    Note over Customer,Orders: 2. Order Cancellation & Stock Replenishment
    Customer->>Orders: Cancel Order
    Orders->>Orders: Update OrderStatus (CANCELED)
    Orders-)Stock: Emit AddStock(stockId, units, sellerId)
    Stock->>Stock: Restore stock & evaluate status
    Stock-)Catalogs: Emit CatalogUpdate(sellerId, stockId, units, status)
    Catalogs->>Catalogs: Restore catalog units & status
    Catalogs-)Carts: Emit VerifyCartStock(catalogId, remainingUnits)
    Carts->>Carts: Re-enable cart items (inStock = true)
```

### Detailed Event & Request Flows

1. **Passwordless Authentication & OTP:**
   * `POST /auth/login` requests an OTP.
   * `OtpServiceImpl` generates a 6-digit numeric OTP, securely hashes it using **BCrypt** (`PasswordEncoder`), checks for existing active sessions, and delivers the raw code via `EmailService`.
   * `POST /auth/verify/otp` compares the input against the BCrypt hash using `passwordEncoder.matches(...)`. If no active OTP session exists, throws `OtpSessionNotFoundException`.
   * Upon successful verification, access and refresh tokens are issued via secure HttpOnly cookies with refresh token rotation.

2. **Shopping Cart & Checkout (Single & Bulk):**
   * Customer adds items via `POST /api/customer/cart`. The cart verifies quantity against stock via `CatalogService` and sets `inStock = true`.
   * Customer initiates checkout via `POST /api/customer/cart/purchase/{cartId}` or `POST /api/customer/cart/purchase/all`.
   * `CartServiceImpl` emits `CartOrderRequest` or `BulkCartOrderRequest`, marking the carts as `ORDERED`.
   * `OrderEventHandler` listens via `@ApplicationModuleListener`, resolves the customer's default address via `AddressService.getDefaultAddressByCustomerId(...)`, verifies stock, creates the order (`PLACED`), and emits `ReduceStock`.

3. **Synchronized Stock & Dynamic Cart Verification:**
   * When `ReduceStock` or `AddStock` is received by `StockEventHandler`, `StockServiceImpl` updates inventory. If units reach 0, status transitions to `OUT_OF_STOCK`. If replenished from 0, status transitions to `AVAILABLE`.
   * `StockServiceImpl` emits `CatalogUpdate`.
   * `CatalogEventHandler` receives `CatalogUpdate`, updates the storefront record, and emits `VerifyCartStock(catalogId, units)`.
   * `CartEventHandler` receives `VerifyCartStock`, locates active customer cart entries for that catalog item, and dynamically adjusts the `inStock` boolean flag.

4. **Distributed Rate Limiting (`ratelimit` & `security`):**
   * `RateLimitFilter` runs at filter order `-99` (immediately after Spring Security's chain at `-100`), so `JwtAuthenticationFilter` has already populated the `SecurityContext`.
   * **Identity Resolution:** `SecurityContextIdentityResolver` (in `security`) implements `AuthenticatedIdentityResolver` to supply `appUserId` for authenticated callers without throwing on anonymous requests.
   * **Tiered & Path-Based Buckets (Bucket4j + Redis Lettuce):**
     * **Authenticated Tier:** Keyed by `user:<appUserId>` (default: `100` req/min, fail-open).
     * **Anonymous Tier:** Keyed by `ip:<clientIp>` via `ClientIp` (`getRemoteAddr()`, normalizing IPv6 to `/64` prefixes; default: `60` req/min, fail-open).
     * **Path Rules:** First matching rule in `app.rate-limit.rules` applies in addition to the tier limit (default `auth` rule on `/auth/**`: `20` req/min, **fail-closed** with `503 Service Unavailable` if Redis is unreachable).
   * **Exclusions & Headers:** Skips `OPTIONS` preflight requests and `excludedPaths` (default `/actuator/**`). Emits `X-RateLimit-Remaining` on allowed requests and returns `429 Too Many Requests` with `Retry-After` and a JSON `ErrorResponse` when throttled.

---

## API Endpoints Reference

### Public & Authentication Endpoints
| HTTP Method | Endpoint | Access | Description |
| :--- | :--- | :--- | :--- |
| `GET` | `/` | Public | Application healthcheck (`Application is running`). |
| `GET` | `/actuator/**` | Public | Spring Boot & Spring Modulith Actuator endpoints. |
| `POST` | `/auth/register` | Public | Register a new user (`fullName`, `email`, `phoneNumber`, `role`). Validates Indian phone number format. |
| `POST` | `/auth/login` | Public | Request a 6-digit one-time password (OTP) sent to email. |
| `POST` | `/auth/verify/otp` | Public | Verify OTP with BCrypt matching; receives access token and refresh token in cookies. |
| `POST` | `/auth/refresh` | Public | Rotate refresh token and issue a new access token via cookie. |
| `GET` | `/api/logout` | Authenticated | Invalidate refresh token and clear session cookies. |

### Seller Endpoints (`SELLER` Authority)
| HTTP Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/seller/product` | Register a new product (`productName`, `category`). Returns `201 CREATED`. |
| `GET` | `/api/seller/product/page/{pageNumber}` | Retrieve paginated products belonging to the authenticated seller. |
| `PATCH` | `/api/seller/product/{productId}?status=AVAILABLE` | Update product status (`AVAILABLE`, `UNAVAILABLE`). |
| `POST` | `/api/seller/stock` | Add stock inventory batch for a product (emits `StockResponse`). Returns `201 CREATED`. |
| `GET` | `/api/seller/stock/page/{pageNumber}` | Retrieve paginated stock entries for the seller. |
| `POST` | `/api/seller/stock/{stockId}?units=..` | Add additional units to an existing stock item. |

### Customer Endpoints (`CUSTOMER` Authority)

#### Catalog
| HTTP Method | Endpoint | Description |
| :--- | :--- | :--- |
| `GET` | `/api/customer/catalogs/page/{pageNumber}` | Browse active catalog products (paginated). |
| `GET` | `/api/customer/catalogs/search/product-name/page/{pageNumber}?productName=..` | Search catalog items by name. |

#### Shopping Cart (`carts`)
| HTTP Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/customer/cart` | Add a product to the cart (`catalogId`, `quantity`). Validates quantity and prevents duplicate active carts. |
| `GET` | `/api/customer/cart/list/active` | Retrieve all active cart items (`CartStatus.CART`) with real-time `inStock` flags. |
| `POST` | `/api/customer/cart/remove/{cartId}` | Remove an item from the cart (sets status to `REMOVED`). |
| `POST` | `/api/customer/cart/purchase/{cartId}` | Purchase a single cart item. Emits `CartOrderRequest` event and marks cart `ORDERED`. |
| `POST` | `/api/customer/cart/purchase/all` | Bulk purchase all active, in-stock cart items. Emits `BulkCartOrderRequest` event. |

#### Addresses
| HTTP Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/customer/address` | Add delivery address (Max 5 per user, validates Indian zipcode, supports `isDefault`). Returns `201 CREATED`. |
| `PATCH` | `/api/customer/address/{addressId}` | Update existing address fields via `AddressUpdateRequest`. |

#### Orders
| HTTP Method | Endpoint | Description |
| :--- | :--- | :--- |
| `POST` | `/api/customer/order` | Place an order directly (`catalogId`, `addressId`, `quantity`, `paymentOption`). Validates address ownership and stock. |
| `GET` | `/api/customer/order/list/active` | Retrieve all active orders (`OrderStatus.PLACED`) for the authenticated customer. |
| `POST` | `/api/customer/order/cancel/{orderId}` | Cancel an order (`CANCELED`) and automatically replenish inventory units via `AddStock`. |

---

## Testing & Quality Assurance

The codebase includes comprehensive integration, unit, and validation tests written with **JUnit 5**, **Mockito**, and **Spring Modulith Test**:

### 1. Architectural Verification (`ModularityTests`)
* `ModularityTests#verifiesModularStructure`: Verifies package boundaries, access restrictions, and detects circular dependencies across all modules using `ApplicationModules.of(MarketplaceApplication.class).verify()`.
* `ModularityTests#createModuleDocumentation`: Uses Spring Modulith's `Documenter` to generate C4 PlantUML component diagrams and AsciiDoc documentation into `target/spring-modulith-docs/`.

### 2. User Module Tests
* **`AppUserServiceImplTest` (`@ApplicationModuleTest`)**:
  * `validateUserByEmailShouldReturnTrueOnSuccess`: Verifies email validation logic, valid formats, and null handling.
  * `validateByIdShouldReturnTrueOnSuccess`: Verifies user ID lookup, negative ID assertions, zero, and null bounds.
  * `testGetIdByEmailShouldReturnUserId`: Verifies retrieving internal `appUserId` by email.
  * `testFindByEmailShouldReturnAppUserDto` & `testFindByIdShouldReturnAppUserDto`: Verifies entity-to-DTO mapping and retrieval.
* **`AppUserServiceImplMockTest` (`@ApplicationModuleTest`, Mockito)**:
  * `shouldSaveAppUserSuccessfully`: Verifies repository interaction on valid user onboarding.
  * `shouldMapAndSaveAppUserCorrectly`: Uses `ArgumentCaptor` to assert correct mapping of `fullName`, `email`, `phoneNumber`, and `role`.
  * `shouldThrowExceptionForInvalidRole`: Verifies that invalid role inputs throw `IllegalArgumentException` and repository `save()` is never invoked.

### 3. Authentication & OTP Module Tests
* **`OtpGeneratorTest` (`@ApplicationModuleTest`)**:
  * `verifyTheLengthOfOtp`: `@RepeatedTest(50)` asserting 6-digit numeric OTP generation across multiple iterations.
* **`OtpRepositoryTest` (`@ApplicationModuleTest`)**:
  * Custom repository queries: `findByAppUserId`, `findByAppUserIdOrderByCreatedAtDesc`.
  * Verifies handling of null IDs, invalid IDs (`EmptyResultDataAccessException`), and expiration date assertions (`isBefore(LocalDateTime.now())`).
* **`OtpServiceImplTest` (`@ApplicationModuleTest`, `@MockitoBean EmailService`)**:
  * `shouldThrowExceptionOnUnRegisteredEmailAndNullForCreate`: Ensures unregistered emails and null inputs throw `UserNotFoundException` or `IllegalArgumentException`.
  * `shouldGenerateOtpForValidEmailForCreate`: Verifies successful OTP creation and prevents duplicate active OTP generation.
* **`OtpServiceImplMockTest` (`@ApplicationModuleTest`, Mockito)**:
  * `verifyOtpSavedSuccessfullyAndValuesAreMapped`: Verifies BCrypt salted hashing (`encoder.encode`), entity persistence, and token property mappings.
  * `verifyOtpWithValidEmailAndOtp`: Verifies OTP matching and validation logic.

### 4. Custom Validation Tests
* **`PhoneNumberValidatorTests` (`@ApplicationModuleTest`)**:
  * Parameterized tests with `@ValueSource` testing valid 10-digit Indian mobile formats (prefixes `+91`, `91`, `0`, spaces, hyphens).
  * Parameterized tests verifying rejection of invalid phone numbers (non-numeric, incorrect lengths, invalid country codes).
* **`EmailValidatorTests` (`@ApplicationModuleTest`)**:
  * Parameterized tests validating standard and corporate email formats.
  * Parameterized tests verifying rejection of malformed emails.
* **`ZipcodeValidatorTests` (`@ApplicationModuleTest`)**:
  * Verifies Indian 6-digit postal pin codes and boundary conditions.

---

## Running Locally

### Prerequisites
* **Java 25** installed and configured
* **MySQL** database instance
* **Redis** instance (standalone/sentinel) for distributed Bucket4j rate limiting

### 1. Run Tests
```bash
./mvnw test
```

### 2. Run Application
```bash
./mvnw spring-boot:run
```

### 3. Inspect Spring Modulith Actuator
```
http://localhost:8080/actuator/modulith
```
