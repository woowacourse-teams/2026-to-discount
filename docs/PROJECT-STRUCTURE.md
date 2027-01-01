# 프로젝트 구조

<!-- structure-inputs
api/.gitattributes
api/.github/workflows/deploy.yml
api/.gitignore
api/README.md
api/build.gradle
api/deploy/dev/README.md
api/deploy/dev/deploy.py
api/deploy/dev/development.env
api/deploy/dev/nginx-locations.conf
api/deploy/dev/nginx-request-id.conf
api/deploy/dev/provision.sh
api/deploy/dev/sync_offers.py
api/deploy/dev/test_deploy.py
api/deploy/dev/test_sync_offers.py
api/deploy/dev/todiscount-be-dev.service
api/deploy/prod/README.md
api/deploy/prod/deploy_message.py
api/deploy/prod/stage_deploy.py
api/deploy/prod/test_deploy_message.py
api/deploy/prod/test_deploy_workflows.py
api/deploy/prod/test_stage_deploy.py
api/gradle/wrapper/gradle-wrapper.jar
api/gradle/wrapper/gradle-wrapper.properties
api/gradlew
api/gradlew.bat
api/load-tests/.gitignore
api/load-tests/README.md
api/load-tests/actions_api.py
api/load-tests/cloud-run.py
api/load-tests/compression-experiment.py
api/load-tests/read-api.js
api/load-tests/run.py
api/load-tests/runner-preflight.py
api/load-tests/server-monitor.py
api/load-tests/server-snapshot.py
api/load-tests/summarize.py
api/load-tests/test_actions_runner.py
api/load-tests/test_guard.py
api/settings.gradle
api/src/main/java/com/discounttracker/DiscountApiApplication.java
api/src/main/java/com/discounttracker/analytics/AnalyticsEventService.java
api/src/main/java/com/discounttracker/analytics/ClientFingerprint.java
api/src/main/java/com/discounttracker/analytics/CrawlerName.java
api/src/main/java/com/discounttracker/analytics/EventController.java
api/src/main/java/com/discounttracker/analytics/EventLog.java
api/src/main/java/com/discounttracker/analytics/EventLogFiles.java
api/src/main/java/com/discounttracker/analytics/EventLogPosition.java
api/src/main/java/com/discounttracker/analytics/EventLogSnapshot.java
api/src/main/java/com/discounttracker/analytics/EventRateLimiter.java
api/src/main/java/com/discounttracker/analytics/GifticonStore.java
api/src/main/java/com/discounttracker/analytics/PmfSurveyDemoController.java
api/src/main/java/com/discounttracker/analytics/PmfSurveyService.java
api/src/main/java/com/discounttracker/analytics/PopularityIndex.java
api/src/main/java/com/discounttracker/analytics/PostHogClient.java
api/src/main/java/com/discounttracker/analytics/PostHogConfiguration.java
api/src/main/java/com/discounttracker/analytics/PostHogDelivery.java
api/src/main/java/com/discounttracker/analytics/PostHogEvent.java
api/src/main/java/com/discounttracker/analytics/PostHogEventMapper.java
api/src/main/java/com/discounttracker/analytics/PostHogForwardingWorker.java
api/src/main/java/com/discounttracker/analytics/PostHogOutbox.java
api/src/main/java/com/discounttracker/analytics/PostHogProperties.java
api/src/main/java/com/discounttracker/analytics/ReportAdminController.java
api/src/main/java/com/discounttracker/analytics/ReportController.java
api/src/main/java/com/discounttracker/analytics/ReportLedger.java
api/src/main/java/com/discounttracker/analytics/ReportRateLimiter.java
api/src/main/java/com/discounttracker/analytics/SlackReporter.java
api/src/main/java/com/discounttracker/analytics/SurveyAdminController.java
api/src/main/java/com/discounttracker/analytics/SurveyController.java
api/src/main/java/com/discounttracker/analytics/SurveyEligibility.java
api/src/main/java/com/discounttracker/analytics/SurveyService.java
api/src/main/java/com/discounttracker/analytics/SurveySettings.java
api/src/main/java/com/discounttracker/analytics/SurveyText.java
api/src/main/java/com/discounttracker/analytics/VisitEvent.java
api/src/main/java/com/discounttracker/analytics/VisitorTable.java
api/src/main/java/com/discounttracker/banner/Banner.java
api/src/main/java/com/discounttracker/banner/BannerAmount.java
api/src/main/java/com/discounttracker/banner/BannerCatalog.java
api/src/main/java/com/discounttracker/banner/BannerOffers.java
api/src/main/java/com/discounttracker/banner/BannerSpec.java
api/src/main/java/com/discounttracker/banner/BannerText.java
api/src/main/java/com/discounttracker/brand/Brand.java
api/src/main/java/com/discounttracker/brand/BrandCatalog.java
api/src/main/java/com/discounttracker/brand/Category.java
api/src/main/java/com/discounttracker/comparison/BrandComparison.java
api/src/main/java/com/discounttracker/comparison/BrandComparisonService.java
api/src/main/java/com/discounttracker/history/BrandDay.java
api/src/main/java/com/discounttracker/history/DayState.java
api/src/main/java/com/discounttracker/history/HistoryBundles.java
api/src/main/java/com/discounttracker/history/HistoryRepository.java
api/src/main/java/com/discounttracker/history/HistoryResponse.java
api/src/main/java/com/discounttracker/history/OfferHistory.java
api/src/main/java/com/discounttracker/history/WithheldReason.java
api/src/main/java/com/discounttracker/insight/InsightService.java
api/src/main/java/com/discounttracker/offer/AmountKind.java
api/src/main/java/com/discounttracker/offer/Certainty.java
api/src/main/java/com/discounttracker/offer/DiscountLadder.java
api/src/main/java/com/discounttracker/offer/DiscountTier.java
api/src/main/java/com/discounttracker/offer/FirstComeLinkFilter.java
api/src/main/java/com/discounttracker/offer/LinkSource.java
api/src/main/java/com/discounttracker/offer/Membership.java
api/src/main/java/com/discounttracker/offer/Offer.java
api/src/main/java/com/discounttracker/offer/OfferComparison.java
api/src/main/java/com/discounttracker/offer/OfferRecord.java
api/src/main/java/com/discounttracker/offer/OfferRepository.java
api/src/main/java/com/discounttracker/offer/OfferStartupLoader.java
api/src/main/java/com/discounttracker/offer/OfferStatus.java
api/src/main/java/com/discounttracker/push/BannerNotificationService.java
api/src/main/java/com/discounttracker/push/BannerNotificationState.java
api/src/main/java/com/discounttracker/push/DailyOfferNotification.java
api/src/main/java/com/discounttracker/push/NewOfferNotificationService.java
api/src/main/java/com/discounttracker/push/PushEndpointPolicy.java
api/src/main/java/com/discounttracker/push/PushMessageFactory.java
api/src/main/java/com/discounttracker/push/PushProperties.java
api/src/main/java/com/discounttracker/push/PushStateStore.java
api/src/main/java/com/discounttracker/push/PushSubscription.java
api/src/main/java/com/discounttracker/push/PushTrackingToken.java
api/src/main/java/com/discounttracker/push/SubscriptionsRead.java
api/src/main/java/com/discounttracker/push/WebPushSender.java
api/src/main/java/com/discounttracker/sharing/ShareLinkController.java
api/src/main/java/com/discounttracker/sharing/ShareLinkStore.java
api/src/main/java/com/discounttracker/storage/AppendOnlyFile.java
api/src/main/java/com/discounttracker/storage/InterProcessFileLock.java
api/src/main/java/com/discounttracker/web/BannerController.java
api/src/main/java/com/discounttracker/web/BrandController.java
api/src/main/java/com/discounttracker/web/GlobalExceptionHandler.java
api/src/main/java/com/discounttracker/web/InsightAdminController.java
api/src/main/java/com/discounttracker/web/InsightController.java
api/src/main/java/com/discounttracker/web/OpsAuth.java
api/src/main/java/com/discounttracker/web/PushAdminController.java
api/src/main/java/com/discounttracker/web/PushSubscriptionController.java
api/src/main/java/com/discounttracker/web/PushTrackingController.java
api/src/main/java/com/discounttracker/web/RequestIdFilter.java
api/src/main/java/com/discounttracker/web/WebConfig.java
api/src/main/resources/application.yml
api/src/main/resources/banners.yml
api/src/main/resources/brands.yml
api/src/main/resources/data/export.json
api/src/main/resources/data/history.json
api/src/test/http/reload.http
api/src/test/http/reloadRemoteServer.http
api/src/test/java/com/discounttracker/DiscountApiApplicationTests.java
api/src/test/java/com/discounttracker/analytics/AnalyticsEventServiceTest.java
api/src/test/java/com/discounttracker/analytics/AuditAnalyticsTest.java
api/src/test/java/com/discounttracker/analytics/ClientFingerprintTest.java
api/src/test/java/com/discounttracker/analytics/CrawlerNameTest.java
api/src/test/java/com/discounttracker/analytics/EventControllerTest.java
api/src/test/java/com/discounttracker/analytics/EventLogDailyTest.java
api/src/test/java/com/discounttracker/analytics/EventLogSnapshotTest.java
api/src/test/java/com/discounttracker/analytics/EventLogTest.java
api/src/test/java/com/discounttracker/analytics/GifticonStoreTest.java
api/src/test/java/com/discounttracker/analytics/PmfSurveyControllerTest.java
api/src/test/java/com/discounttracker/analytics/PmfSurveyServiceTest.java
api/src/test/java/com/discounttracker/analytics/PopularityIndexTest.java
api/src/test/java/com/discounttracker/analytics/PostHogClientTest.java
api/src/test/java/com/discounttracker/analytics/PostHogEventMapperTest.java
api/src/test/java/com/discounttracker/analytics/PostHogForwardingWorkerTest.java
api/src/test/java/com/discounttracker/analytics/PostHogOutboxTest.java
api/src/test/java/com/discounttracker/analytics/PostHogPropertiesTest.java
api/src/test/java/com/discounttracker/analytics/ReportAdminControllerTest.java
api/src/test/java/com/discounttracker/analytics/ReportControllerTest.java
api/src/test/java/com/discounttracker/analytics/ReportLedgerTest.java
api/src/test/java/com/discounttracker/analytics/ReportMineTest.java
api/src/test/java/com/discounttracker/analytics/SurveyAdminControllerTest.java
api/src/test/java/com/discounttracker/analytics/SurveyControllerTest.java
api/src/test/java/com/discounttracker/analytics/SurveyEligibilityTest.java
api/src/test/java/com/discounttracker/analytics/SurveySettingsTest.java
api/src/test/java/com/discounttracker/analytics/SurveyTextTest.java
api/src/test/java/com/discounttracker/analytics/VisitEventTest.java
api/src/test/java/com/discounttracker/banner/BannerAmountTest.java
api/src/test/java/com/discounttracker/banner/BannerBuilderTest.java
api/src/test/java/com/discounttracker/banner/BannerCatalogAuditTest.java
api/src/test/java/com/discounttracker/banner/BannerCatalogMemoTest.java
api/src/test/java/com/discounttracker/banner/BannerCatalogTest.java
api/src/test/java/com/discounttracker/banner/BannerContractTest.java
api/src/test/java/com/discounttracker/banner/BannerFieldsTest.java
api/src/test/java/com/discounttracker/banner/BannerGroupTest.java
api/src/test/java/com/discounttracker/banner/BannerOffersViaTest.java
api/src/test/java/com/discounttracker/banner/BannerProbe.java
api/src/test/java/com/discounttracker/banner/BannerTextTest.java
api/src/test/java/com/discounttracker/banner/PlatformContractTest.java
api/src/test/java/com/discounttracker/brand/BrandAliasContractTest.java
api/src/test/java/com/discounttracker/brand/BrandCatalogTest.java
api/src/test/java/com/discounttracker/comparison/BannerOfferCertaintyTest.java
api/src/test/java/com/discounttracker/comparison/BrandComparisonMemoTest.java
api/src/test/java/com/discounttracker/comparison/BrandComparisonServiceTest.java
api/src/test/java/com/discounttracker/comparison/ComparisonProbe.java
api/src/test/java/com/discounttracker/comparison/TargetedBannerTest.java
api/src/test/java/com/discounttracker/history/HistoryBundlesTest.java
api/src/test/java/com/discounttracker/history/HistoryRepositoryAuditTest.java
api/src/test/java/com/discounttracker/history/HistoryRepositoryTest.java
api/src/test/java/com/discounttracker/history/OfferHistoryTest.java
api/src/test/java/com/discounttracker/insight/InsightServiceTest.java
api/src/test/java/com/discounttracker/offer/CertaintyTest.java
api/src/test/java/com/discounttracker/offer/DiscountLadderTest.java
api/src/test/java/com/discounttracker/offer/FirstComeLinkFilterTest.java
api/src/test/java/com/discounttracker/offer/OfferCertaintyTest.java
api/src/test/java/com/discounttracker/offer/OfferComparisonTest.java
api/src/test/java/com/discounttracker/offer/OfferContractTest.java
api/src/test/java/com/discounttracker/offer/OfferConvergenceTest.java
api/src/test/java/com/discounttracker/offer/OfferRecordTest.java
api/src/test/java/com/discounttracker/offer/OfferRepositoryTest.java
api/src/test/java/com/discounttracker/push/BannerNotificationServiceTest.java
api/src/test/java/com/discounttracker/push/NewOfferNotificationServiceTest.java
api/src/test/java/com/discounttracker/push/PushAuditTest.java
api/src/test/java/com/discounttracker/push/PushEndpointPolicyTest.java
api/src/test/java/com/discounttracker/push/PushStateStoreTest.java
api/src/test/java/com/discounttracker/sharing/ShareLinkControllerTest.java
api/src/test/java/com/discounttracker/sharing/ShareLinkStoreAuditTest.java
api/src/test/java/com/discounttracker/sharing/ShareLinkStoreTest.java
api/src/test/java/com/discounttracker/storage/AppendOnlyFileTest.java
api/src/test/java/com/discounttracker/storage/GifticonStoreMultiProcessTest.java
api/src/test/java/com/discounttracker/storage/InterProcessFileLockAuditTest.java
api/src/test/java/com/discounttracker/storage/InterProcessFileLockTest.java
api/src/test/java/com/discounttracker/storage/MultiProcess.java
api/src/test/java/com/discounttracker/storage/PushStateStoreMultiProcessTest.java
api/src/test/java/com/discounttracker/storage/ShareLinkStoreMultiProcessTest.java
api/src/test/java/com/discounttracker/storage/StoreWorker.java
api/src/test/java/com/discounttracker/web/BrandControllerTest.java
api/src/test/java/com/discounttracker/web/BrandHistoryEndpointTest.java
api/src/test/java/com/discounttracker/web/BrandsResponseContractTest.java
api/src/test/java/com/discounttracker/web/DevelopmentCorsTest.java
api/src/test/java/com/discounttracker/web/GlobalExceptionHandlerTest.java
api/src/test/java/com/discounttracker/web/HistoryBodyContractTest.java
api/src/test/java/com/discounttracker/web/InsightAdminControllerTest.java
api/src/test/java/com/discounttracker/web/InsightControllerTest.java
api/src/test/java/com/discounttracker/web/JsonCompressionIntegrationTest.java
api/src/test/java/com/discounttracker/web/PerformanceMetricsIntegrationTest.java
api/src/test/java/com/discounttracker/web/PushAdminControllerTest.java
api/src/test/java/com/discounttracker/web/PushAdminCorsTest.java
api/src/test/java/com/discounttracker/web/PushStateWriteEntryPointTest.java
api/src/test/java/com/discounttracker/web/PushSubscriptionHttpTest.java
api/src/test/java/com/discounttracker/web/PushTrackingControllerTest.java
api/src/test/java/com/discounttracker/web/ReportCorsTest.java
api/src/test/java/com/discounttracker/web/RequestIdFilterTest.java
api/src/test/java/com/discounttracker/web/RequestIdIntegrationTest.java
api/src/test/java/com/discounttracker/web/SurveyAdminCorsTest.java
api/src/test/resources/contracts/banner-cases.json
api/src/test/resources/contracts/banners-response.json
api/src/test/resources/contracts/brand-alias-cases.json
api/src/test/resources/contracts/brands-response.json
api/src/test/resources/contracts/certainty-cases.json
api/src/test/resources/contracts/fixtures/banners.yml
api/src/test/resources/contracts/fixtures/brands.yml
api/src/test/resources/contracts/fixtures/export.json
api/src/test/resources/contracts/fixtures/history.json
api/src/test/resources/contracts/offer-cases.json
api/src/test/resources/contracts/platforms.json
api/src/test/resources/contracts/survey-settings-response.json
api/src/test/resources/contracts/visitor-table-case.json
api/src/test/resources/history-contract.json
api/src/test/resources/reports/legacy-reports.jsonl
web/.env.example
web/.env.production
web/.gitignore
web/.oxlintrc.json
web/README.md
web/api/share.js
web/api/ssr.js
web/eslint.config.js
web/index.html
web/middleware.js
web/package-lock.json
web/package.json
web/scripts/api-repo.mjs
web/scripts/build-logo-manifest.mjs
web/scripts/build-platform-icons.py
web/scripts/dev/README.md
web/scripts/dev/banner-measure.mjs
web/scripts/dev/banner-shot.mjs
web/scripts/dev/build-ui-kit.py
web/scripts/dev/capture-dom.mjs
web/scripts/dev/fixtures/DATE
web/scripts/dev/fixtures/banners.json
web/scripts/dev/fixtures/brands.json
web/scripts/dev/layout-check.js
web/scripts/dev/layout-report.py
web/scripts/dev/load-interact.mjs
web/scripts/dev/load-tbt.mjs
web/scripts/dev/load-tbt.test.mjs
web/scripts/dev/test_layout_report.py
web/scripts/indexnow.mjs
web/scripts/make-logo-webp.py
web/scripts/prerender.mjs
web/scripts/promote-dev-deployment.mjs
web/scripts/run-node-tests.mjs
web/scripts/ssr-template.mjs
web/scripts/verify-analytics-event-contract.mjs
web/scripts/verify-analytics-event-id.mjs
web/scripts/verify-api-base.mjs
web/scripts/verify-brand-route.mjs
web/scripts/verify-dev-deployment.mjs
web/scripts/verify-dev-output.mjs
web/scripts/verify-first-paint-chunks.mjs
web/scripts/verify-posthog-sdk.mjs
web/scripts/verify-search-filters.mjs
web/src/App.css
web/src/App.jsx
web/src/BestHistoryChart.jsx
web/src/BrandGridSkeleton.jsx
web/src/BrandSuggestions.jsx
web/src/ErrorBoundary.jsx
web/src/EventBanner.jsx
web/src/FilterSheet.jsx
web/src/FirstVisitGuide.jsx
web/src/HiddenBrandsSheet.jsx
web/src/HideBrandAsk.jsx
web/src/HistoryPlatformChips.jsx
web/src/MenuBar.jsx
web/src/MyReports.jsx
web/src/OfferChip.jsx
web/src/OfferShareButton.jsx
web/src/PopularDock.jsx
web/src/PopularStrip.jsx
web/src/PushNotificationSetting.jsx
web/src/ReportButton.jsx
web/src/SiteFooter.jsx
web/src/SurveyCard.jsx
web/src/SurveyCard.test.js
web/src/TopBarB.jsx
web/src/aboutPage.test.js
web/src/analytics-context.js
web/src/analytics-context.test.js
web/src/analytics.js
web/src/api.js
web/src/api.test.js
web/src/apiBase.js
web/src/apiBase.test.js
web/src/auditCharacterization.test.js
web/src/backClose.js
web/src/backClose.test.js
web/src/bannerAnalytics.js
web/src/bannerAnalytics.test.js
web/src/bannerContract.test.js
web/src/bannerHoldout.js
web/src/bannerHoldout.test.js
web/src/bannerMembers.js
web/src/bannerMembers.test.js
web/src/bannerScroll.js
web/src/bannerScroll.test.js
web/src/bannerTag.js
web/src/bannerTag.test.js
web/src/brandAutocomplete.js
web/src/brandAutocomplete.test.js
web/src/brandColor.js
web/src/brandImpression.js
web/src/brandImpression.test.js
web/src/brandReactions.js
web/src/brandReactions.test.js
web/src/cardId.js
web/src/cardShift.js
web/src/cardShift.test.js
web/src/chunkReload.js
web/src/chunkReload.test.js
web/src/couponModel.js
web/src/couponModel.test.js
web/src/dayRollover.js
web/src/dayRollover.test.js
web/src/devPromotion.test.js
web/src/entry-server.jsx
web/src/filters.js
web/src/filters.test.js
web/src/firstVisitGuide.js
web/src/firstVisitGuide.test.js
web/src/fixtures/public-metrics-overview.json
web/src/ga4.js
web/src/hiddenBrands.js
web/src/hiddenBrands.test.js
web/src/historyChart.js
web/src/historyChart.test.js
web/src/homeRollout.test.js
web/src/lazyRetry.js
web/src/lazyRetry.test.js
web/src/linkPreviewMeta.test.js
web/src/linkReturn.js
web/src/linkReturn.test.js
web/src/logoManifest.js
web/src/logoManifest.test.js
web/src/logoSrc.js
web/src/logos.jsx
web/src/main.jsx
web/src/myReports.test.js
web/src/offerChip.snapshot.json
web/src/offerChip.test.js
web/src/offerContract.test.js
web/src/offerLink.js
web/src/offerLink.test.js
web/src/offerLinkWeb.test.js
web/src/offerSharing.js
web/src/offerSharing.test.js
web/src/offerTieOrder.test.js
web/src/overviewLive.test.js
web/src/pageNow.js
web/src/pageNow.test.js
web/src/platformBadge.test.js
web/src/platformIcons.js
web/src/platforms.js
web/src/platformsContract.test.js
web/src/pmfSurvey.js
web/src/pmfSurvey.test.js
web/src/popularDock.test.js
web/src/popularStrip.js
web/src/popularStrip.test.js
web/src/posthog.js
web/src/posthogDelivery.js
web/src/posthogDelivery.test.js
web/src/prerenderBestAmount.test.js
web/src/prerenderBreadcrumb.test.js
web/src/privacy.js
web/src/pushNotifications.js
web/src/pushNotifications.test.js
web/src/pushPrompt.js
web/src/pushPrompt.test.js
web/src/pushSyncRetry.js
web/src/pushSyncRetry.test.js
web/src/report.js
web/src/report.test.js
web/src/seoulDate.js
web/src/shareAttribution.js
web/src/shareAttribution.test.js
web/src/sheetParts.jsx
web/src/shells/my-brands-v2/ChartBoundary.jsx
web/src/shells/my-brands-v2/ChartBoundary.test.js
web/src/shells/my-brands-v2/DetailSheet.jsx
web/src/shells/my-brands-v2/HistoryNotice.jsx
web/src/shells/my-brands-v2/HistoryNotice.test.js
web/src/shells/my-brands-v2/PriceChart.jsx
web/src/shells/my-brands-v2/V2Card.jsx
web/src/shells/my-brands-v2/data.js
web/src/shells/my-brands-v2/data.test.js
web/src/shells/my-brands-v2/historyCache.js
web/src/shells/my-brands-v2/historyCache.test.js
web/src/shells/my-brands-v2/loadPriceChart.js
web/src/shells/my-brands-v2/loadPriceChart.test.js
web/src/shells/my-brands-v2/my-brands-v2.css
web/src/shells/my-brands-v2/parts.jsx
web/src/shells/my-brands-v2/platform-logos/baemin.png
web/src/shells/my-brands-v2/platform-logos/coupangeats.svg
web/src/shells/my-brands-v2/platform-logos/ddangyo.png
web/src/shells/my-brands-v2/platform-logos/yogiyo.svg
web/src/shells/my-brands-v2/priceChartImport.test.js
web/src/shells/my-brands-v2/share.png
web/src/shortShareLink.js
web/src/shortShareLink.test.js
web/src/shortShareRedirect.js
web/src/sourceProps.test.js
web/src/ssrHome.test.js
web/src/ssrJson.js
web/src/ssrJson.test.js
web/src/styles/banner.css
web/src/styles/base.css
web/src/styles/brand-card.css
web/src/styles/card-foot-bar.css
web/src/styles/cat-bar.css
web/src/styles/filter-sheet.css
web/src/styles/first-guide.css
web/src/styles/footer-push.css
web/src/styles/hidden-brands.css
web/src/styles/hide-ask.css
web/src/styles/hist.css
web/src/styles/offer-sharing.css
web/src/styles/offer-tabs.css
web/src/styles/overflow.css
web/src/styles/platform-icons.css
web/src/styles/popular-strip.css
web/src/styles/report.css
web/src/styles/status.css
web/src/styles/survey-dock.css
web/src/styles/survey.css
web/src/styles/topbar-b.css
web/src/styles/topbar-overrides.css
web/src/surveyQuestions.js
web/src/telemetry.js
web/src/useBannerSlider.js
web/src/useBrandAutocomplete.js
web/src/useChartScrub.js
web/src/useChartScrub.test.js
web/src/useHomeList.js
web/src/useOverlay.js
web/src/useOverlay.test.js
web/src/useShareTargetFocus.js
web/src/useSharedOffer.js
web/src/useSurvey.js
web/src/useSurvey.test.js
web/src/variant.js
web/src/vercelHeaders.test.js
web/vercel.json
web/vite.config.js
-->

이 문서는 추적된 구조 입력 경로를 기준으로 자동 생성된다. 설명 계약은
[`ORCHESTRATION.md`](ORCHESTRATION.md), 결정 정본은
[`decisions/`](decisions/)를 따른다.

## 한눈에 보기

```mermaid
flowchart LR
    apps[배달앱 공개 화면] --> capture[Tracker 판독 입력]
    capture --> ledger[(log.jsonl 원장)]
    ledger --> export[(export.json)]
    export --> offers[API offer]
    brands[brands.yml] --> catalog[API brand]
    banners[banners.yml] --> banner[API banner]
    offers --> compare[API comparison]
    catalog --> compare
    compare --> brandApi[GET /api/brands]
    banner --> bannerApi[GET /api/banners]
    brandApi --> web[React Web]
    bannerApi --> web
    web -->|POST /api/events| analytics[API analytics]
    analytics --> events[(events.jsonl)]
```

## 배포 경계

수집기(비공개 저장소)는 서버로 직접 배포한다 - 이 모노레포를 거치지 않는다
([`ADR-002`](decisions/ADR-002-mono-is-the-public-source.md)).

```mermaid
flowchart TB
    repo[이 모노레포] --> mirror[mirror-deploy-repos.yml]
    mirror -->|web/| webRepo[nn98/delivery-discount-web]
    mirror -->|api/| apiRepo[nn98/delivery-discount-api]
    webRepo --> vercel[Vercel Git 배포]
    apiRepo -->|self-hosted 러너, Gradle build 후 재시작| oci[OCI, systemd, nginx]
    oci --> apiOrigin["API 오리진 bebeggars.duckdns.org"]
    vercel --> site["웹 beggars-five.vercel.app"]
    site --> apiOrigin
```

## 실행 단위

| 실행 단위 | 책임 | 자동 집계한 구조 입력 파일 수 |
|---|---|---:|
| `api/` | 별칭 정규화, 만료 판정, 비교, 배너, 분석 | 251 |
| `web/` | 브랜드 비교 UI와 행동 이벤트 | 236 |

공개 모노레포에는 수집기(tracker)가 없다 - `tracker/`에는 README만 있다. 이
경계는 [`ADR-002`](decisions/ADR-002-mono-is-the-public-source.md)에
고정돼 있다.

### API

패키지는 기술 계층이 아니라 도메인 책임으로 나뉜다.

| 패키지 | 책임 | Java 소스 수 |
|---|---|---:|
| `analytics/` | 행동 이벤트 수집과 트래픽 집계 | 34 |
| `banner/` | 당일 행사 로드와 날짜 판정 | 6 |
| `brand/` | 대표명, 별칭, 카테고리, 플랫폼 링크 | 3 |
| `comparison/` | 브랜드 단위 결합과 정렬 | 2 |
| `history/` | 새 도메인 패키지, 세부 책임은 코드 확인 | 7 |
| `insight/` | 새 도메인 패키지, 세부 책임은 코드 확인 | 1 |
| `offer/` | 원장 스냅샷 적재, 만료 판정, 오퍼 선택 | 13 |
| `push/` | 새 도메인 패키지, 세부 책임은 코드 확인 | 12 |
| `sharing/` | 새 도메인 패키지, 세부 책임은 코드 확인 | 2 |
| `storage/` | 새 도메인 패키지, 세부 책임은 코드 확인 | 2 |
| `web/` | HTTP 엔드포인트와 CORS | 11 |

HTTP 경계:

- `DELETE /api/push/subscriptions`
- `GET /api/admin/insight/behavior`
- `GET /api/admin/reports`
- `GET /api/admin/survey-settings`
- `GET /api/admin/survey-settings/preview`
- `GET /api/banners`
- `GET /api/brands`
- `GET /api/brands/{brand}/history`
- `GET /api/history`
- `GET /api/insight`
- `GET /api/push/admin/next`
- `GET /api/push/click/{token}`
- `GET /api/push/public-key`
- `GET /api/reports/mine`
- `GET /api/share-links/{code}`
- `GET /api/survey`
- `POST /api/events`
- `POST /api/push/displayed/{token}`
- `POST /api/push/subscriptions`
- `POST /api/reload`
- `POST /api/reports`
- `POST /api/share-links`
- `POST /api/survey`
- `POST /api/survey/demo`
- `POST /api/survey/dismiss`
- `POST /api/survey/follow-up`
- `PUT /api/admin/reports/{id}`
- `PUT /api/admin/survey-settings`
- `PUT /api/push/admin/next`

### Web

| 모듈 | 책임 |
|---|---|
| `App.css` | 스타일 진입점(styles/를 캐스케이드 순서대로 import) |
| `App.jsx` | 브랜드 비교, 분류, 검색 화면 조립 |
| `BestHistoryChart.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `BrandGridSkeleton.jsx` | 로딩 중 카드 자리지킴 |
| `BrandSuggestions.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ErrorBoundary.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `EventBanner.jsx` | 당일 행사 배너 |
| `FilterSheet.jsx` | 앱·분류·정렬 필터 바텀시트(옛 B안, 2026-09-16 A 바에 병합) |
| `FirstVisitGuide.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `HiddenBrandsSheet.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `HideBrandAsk.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `HistoryPlatformChips.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `MenuBar.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `MyReports.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `OfferChip.jsx` | 앱별 할인 칩과 앱 링크 사다리 |
| `OfferShareButton.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `PopularDock.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `PopularStrip.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `PushNotificationSetting.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ReportButton.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `SiteFooter.jsx` | 서비스 안내 푸터 |
| `SurveyCard.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `SurveyCard.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `TopBarB.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `aboutPage.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `analytics-context.js` | 익명 ID와 방문 회차 |
| `analytics-context.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `analytics.js` | 자체 행동 이벤트 |
| `api.js` | 브랜드와 배너 API 호출 |
| `api.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `apiBase.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `apiBase.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `auditCharacterization.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `backClose.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `backClose.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerAnalytics.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerAnalytics.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerContract.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerHoldout.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerHoldout.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerMembers.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerMembers.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerScroll.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerScroll.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerTag.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `bannerTag.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `brandAutocomplete.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `brandAutocomplete.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `brandColor.js` | 배너 색 파생 |
| `brandImpression.js` | 브랜드 헤더 노출 판정과 세션 중복 방지 |
| `brandImpression.test.js` | 브랜드 헤더 노출 판정 검증 |
| `brandReactions.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `brandReactions.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `cardId.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `cardShift.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `cardShift.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `chunkReload.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `chunkReload.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `couponModel.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `couponModel.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `dayRollover.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `dayRollover.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `devPromotion.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `entry-server.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `filters.js` | 필터 상태와 적용·정렬 규칙 |
| `filters.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `firstVisitGuide.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `firstVisitGuide.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ga4.js` | 임시 GA4 측정 |
| `hiddenBrands.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `hiddenBrands.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `historyChart.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `historyChart.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `homeRollout.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `lazyRetry.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `lazyRetry.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `linkPreviewMeta.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `linkReturn.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `linkReturn.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `logoManifest.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `logoManifest.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `logoSrc.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `logos.jsx` | 브랜드와 플랫폼 로고 |
| `main.jsx` | React와 분석 도구 진입점 |
| `myReports.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerChip.snapshot.json` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerChip.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerContract.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerLink.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerLink.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerLinkWeb.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerSharing.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerSharing.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `offerTieOrder.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `overviewLive.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pageNow.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pageNow.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `platformBadge.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `platformIcons.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `platforms.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `platformsContract.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pmfSurvey.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pmfSurvey.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `popularDock.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `popularStrip.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `popularStrip.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `posthog.js` | PostHog SDK 어댑터 |
| `posthogDelivery.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `posthogDelivery.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `prerenderBestAmount.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `prerenderBreadcrumb.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `privacy.js` | DNT/GPC 추적 거부 판정 |
| `pushNotifications.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pushNotifications.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pushPrompt.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pushPrompt.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pushSyncRetry.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `pushSyncRetry.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `report.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `report.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `seoulDate.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `shareAttribution.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `shareAttribution.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `sheetParts.jsx` | 런타임 모듈, 세부 책임은 코드 확인 |
| `shortShareLink.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `shortShareLink.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `shortShareRedirect.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `sourceProps.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ssrHome.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ssrJson.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `ssrJson.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `surveyQuestions.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `telemetry.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useBannerSlider.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useBrandAutocomplete.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useChartScrub.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useChartScrub.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useHomeList.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useOverlay.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useOverlay.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useShareTargetFocus.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useSharedOffer.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useSurvey.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `useSurvey.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |
| `variant.js` | 화면 안 상수(a 고정, A/B 종료 2026-09-15) |
| `vercelHeaders.test.js` | 런타임 모듈, 세부 책임은 코드 확인 |

`public/`은 런타임 자산이지만 대형 로고 목록은 구조 문서에서 제외한다.

## 갱신 방법

```bash
python3 scripts/generate_project_structure.py
python3 scripts/generate_project_structure.py --check
```

생성 시각과 환경별 절대 경로를 넣지 않으므로 같은 Git 상태에서는 같은 문서가
생긴다. CI의 `--check`는 구조에 영향을 주는 소스 변경 뒤 이 문서가 갱신되지
않았으면 실패한다.
