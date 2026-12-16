# Changelog

This file contains all the notable changes done to the Ballerina `cdc` package through the releases.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/),
and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added
- Added event-integration metrics (`event_*`) to the CDC listeners.
- Added the event-integration tags to the CDC handler spans and handler metrics.

### Changed
- Updated the minimum required Ballerina distribution to 2201.14.2.

## [1.5.0]

### Changed
- Updated the minimum required Ballerina distribution to 2201.14.0 (Swan Lake Update 14) with Java 25 support.
- Upgraded the schema history drivers to their Update 14 (Java 25) releases: AWS S3 1.2.0, Azure Blob 1.2.3 and RocketMQ 1.2.2. The Azure Blob and RocketMQ drivers ship Netty 4.2.20.Final, which fixes GraalVM native image builds on Java 25.
- Fixed GraalVM native image builds that include `ballerina/http` (for example through transactions) failing because `io.netty.handler.codec.compression.ZstdConstants` and `ZstdOptions` initialized zstd-jni at build time, by initializing these classes at run time.
- Fixed GraalVM native image builds failing with `UnsatisfiedLinkError: netty_quiche42_linux_x86_64` when the Azure Blob schema history driver is used, by initializing the Netty QUIC and HTTP/3 packages (`io.netty.handler.codec.quic`, `io.netty.handler.codec.http3`) at run time. The driver bundles their classes for `reactor-netty-http` but not the native QUIC library.
- Fixed GraalVM native image builds failing with "Detected an instance of Random/SplittableRandom class in the image heap" when the Azure Blob schema history driver is used, by initializing `io.netty.handler.ssl.SslContext` and its subclasses at run time. `reactor-netty`'s HTTP/3 client setup reaches `SslContext.deriveSessionIdContext`, which reads the static `SecureRandom` that `SslContext` creates.

## [1.4.2]

### Changed
- Fixed GraalVM native image builds failing when a dependency such as `netty-codec-http` initializes Netty at build time, by initializing slf4j at build time and `io.netty.handler.ssl.JdkSslServerContext` and `io.netty.handler.codec.compression.Zstd` at run time.
- Upgraded the AWS S3 schema history driver to 1.1.1, and the Azure Blob and RocketMQ schema history drivers to 1.1.2, which include their own GraalVM native-image metadata.

## [1.4.1]

### Changed
- Fixed the Debezium engine failing to start in GraalVM native images with `Could not initialize class io.debezium.embedded.EmbeddedWorkerConfig`, by registering the Kafka OAuth JWT default classes for reflection, including the Debezium `build.version` resources, and registering the file offset store types for serialization.
- Upgraded the bundled `snappy-java` to 1.1.10.12 to address CVE-2026-108106, CVE-2026-93451 and CVE-2026-116590.

## [1.4.0]

### Changed
- Upgraded the embedded Debezium runtime to 3.5.1.Final.
- Fixed `Listener.start()` to surface Debezium engine startup failures immediately instead of hanging forever.
- Fixed `Listener.gracefulStop()` to wait (bounded by a timeout, escalating to a forced shutdown) for the executor to actually terminate instead of returning immediately, and to report an error rather than discard the executor if it still hasn't terminated.

### Deprecated
- Deprecated the `SCHEMA_ONLY` snapshot mode in favor of `NO_DATA` (Debezium removed `schema_only` in 3.3 / DBZ-8171); `SCHEMA_ONLY` is still accepted and mapped to `no_data`.

## [1.3.2]

### Changed
- Fix liveness check to report not-live immediately after the listener stops

## [1.3.1]

### Changed
- Downgrade no-such-function error when user hasn't created a method, to a warning

## [1.3.0]

### Added
- [Introduce additional Debezium properties](https://github.com/ballerina-platform/ballerina-library/issues/8572)

## [1.2.0]

### Added
- [Introduce a mechanism to detect whether the CDC engine is running](https://github.com/ballerina-platform/ballerina-library/issues/8589)

## [1.1.0]

### Added
- Authentication support for schema storage and offset storage with Kafka

### Changed
- Fix documentation

## [1.0.3] - 2025-05-29

### Changed
- Fixed schema not included in service map key
- Fix data binding error being invoked incorrectly
- Fix payload member throwing null pointer exception

## [1.0.2] - 2025-05-27

### Added
- GraalVM configurations for MSSQL

## [1.0.1] - 2025-05-26

### Added
- GraalVM configurations

## [1.0.0] - 2025-05-22

### Added
- Base cdc:Service, utils, types and compiler plugin
