package ru.posts.publisher.media;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;

import java.util.function.Consumer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.support.StaticListableBeanFactory;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import org.springframework.mock.env.MockEnvironment;
import software.amazon.awssdk.services.s3.S3Client;

class PublisherStorageStartupValidatorTest {

    private final ApplicationContextRunner runner = new ApplicationContextRunner()
            .withUserConfiguration(PublisherMediaConfiguration.class, PublisherStorageStartupValidator.class)
            .withPropertyValues(
                    "posts.publisher.network=vk",
                    "posts.social.vk.base-url=http://social-emulator:8090",
                    "posts.social.ok.base-url=http://social-emulator:8090",
                    "posts.social.max.base-url=http://social-emulator:8090",
                    "posts.social.telegram.base-url=http://social-emulator:8090");

    private ApplicationContextRunner enabled(ApplicationContextRunner base) {
        return base.withPropertyValues(
                "posts.s3.enabled=true",
                "posts.s3.endpoint=http://minio:9090",
                "posts.s3.region=ru-central1",
                "posts.s3.bucket=posts-media",
                "posts.s3.access-key=test-access",
                "posts.s3.secret-key=test-secret");
    }

    @Test
    void localAndTestEnvironmentsCanStartWithoutStorage() {
        runner.run(ctx -> assertThat(ctx).hasNotFailed());
        for (String profile : new String[] {"local", "test", "dev"}) {
            runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles(profile))
                    .run(ctx -> assertThat(ctx).hasNotFailed());
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"prod", "production"})
    void productionProfilesRequireStorage(String profile) {
        ApplicationContextRunner prod =
                runner.withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles(profile));
        prod.run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure())
                    .hasRootCauseInstanceOf(IllegalStateException.class)
                    .rootCause()
                    .hasMessageContaining("media_storage_unconfigured")
                    .hasMessageContaining("POSTS_S3_ENABLED must be true");
        });
        enabled(prod).run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @ParameterizedTest
    @CsvSource({
        "vk,vk,https://api.vk.com",
        "ok,ok,https://api.ok.ru",
        "max,max,https://platform-api.max.ru",
        "max,max,https://platform-api2.max.ru",
        "tg,telegram,https://api.telegram.org"
    })
    void realSocialApisRequireStorageWithoutProfile(String network, String adapter, String url) {
        ApplicationContextRunner live = runner.withPropertyValues(
                "posts.publisher.network=" + network, "posts.social." + adapter + ".base-url=" + url);
        live.run(ctx -> {
            assertThat(ctx).hasFailed();
            assertThat(ctx.getStartupFailure()).rootCause().hasMessageContaining("POSTS_S3_ENABLED must be true");
        });
        live.withPropertyValues("posts.media.require-storage=false")
                .withInitializer(ctx -> ctx.getEnvironment().setActiveProfiles("local"))
                .run(ctx -> assertThat(ctx).hasFailed());
        enabled(live).run(ctx -> assertThat(ctx).hasNotFailed());
    }

    @Test
    void incompleteStorageConfigurationFails() {
        record Case(String variable, Consumer<PublisherS3Properties> change) {}
        var cases = java.util.List.of(
                new Case("POSTS_S3_ENDPOINT", p -> p.setEndpoint("")),
                new Case("POSTS_S3_ENDPOINT", p -> p.setEndpoint("not-a-url")),
                new Case("POSTS_S3_ENDPOINT", p -> p.setEndpoint("ftp://minio:9090")),
                new Case("POSTS_S3_REGION", p -> p.setRegion("")),
                new Case("POSTS_S3_BUCKET", p -> p.setBucket("")),
                new Case("POSTS_S3_ACCESS_KEY", p -> p.setAccessKey("")),
                new Case("POSTS_S3_SECRET_KEY", p -> p.setSecretKey("")));
        for (Case c : cases) {
            PublisherS3Properties p = configured();
            c.change().accept(p);
            assertThatThrownBy(() -> validator(p, true).validate())
                    .isInstanceOf(IllegalStateException.class)
                    .hasMessageContaining(c.variable())
                    .hasMessageNotContaining("test-secret");
        }
        assertThatThrownBy(() -> validator(configured(), false).validate())
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("S3 client is not available");
    }

    private static PublisherS3Properties configured() {
        PublisherS3Properties p = new PublisherS3Properties();
        p.setEnabled(true);
        p.setEndpoint("http://minio:9090");
        p.setAccessKey("test-access");
        p.setSecretKey("test-secret");
        return p;
    }

    private static PublisherStorageStartupValidator validator(PublisherS3Properties p, boolean withClient) {
        StaticListableBeanFactory beans = new StaticListableBeanFactory();
        if (withClient) {
            beans.addBean("s3Client", mock(S3Client.class));
        }
        MockEnvironment env = new MockEnvironment().withProperty("posts.media.require-storage", "true");
        return new PublisherStorageStartupValidator(env, p, beans.getBeanProvider(S3Client.class));
    }

    @Test
    void explicitFlagForcesCheckAndBlankLiveUrlUsesAdapterFallback() {
        runner.withPropertyValues("posts.media.require-storage=true")
                .run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues("posts.social.vk.base-url=")
                .run(ctx -> assertThat(ctx).hasFailed());
    }

    @Test
    void emulatorPublisherIgnoresUnusedNetworks() {
        runner.withPropertyValues("posts.publisher.network=tg", "posts.social.vk.base-url=https://api.vk.com")
                .run(ctx -> assertThat(ctx).hasNotFailed());
    }
}
