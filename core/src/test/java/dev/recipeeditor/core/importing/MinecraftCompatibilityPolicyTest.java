package dev.recipeeditor.core.importing;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import static org.junit.jupiter.api.Assertions.assertEquals;

final class MinecraftCompatibilityPolicyTest {
    private final MinecraftCompatibilityPolicy policy=new MinecraftCompatibilityPolicy();

    @ParameterizedTest
    @CsvSource({"1.7.10,BELOW_MINIMUM_VERSION","1.12.2,BELOW_MINIMUM_VERSION","1.15.2,BELOW_MINIMUM_VERSION",
        "1.9,BELOW_MINIMUM_VERSION","1.15.2-pre1,BELOW_MINIMUM_VERSION","1.16,ELIGIBLE","1.16.5,ELIGIBLE",
        "1.18.2,ELIGIBLE","1.19.2,ELIGIBLE","1.20.1,ELIGIBLE","1.20.6,ELIGIBLE","1.21.1,ELIGIBLE",
        "1.10000,ELIGIBLE","26.3,ELIGIBLE","24w33a,UNVERSIONED_SNAPSHOT","UNKNOWN,UNKNOWN_VERSION"})
    void recognizesMinimumAndFutureVersions(final String reported,final MinecraftCompatibilityPolicy.Eligibility eligibility) {
        assertEquals(eligibility,policy.eligibility(reported));
    }

    @ParameterizedTest
    @CsvSource({"1.21.1,RELEASE","1.21.1-pre2,PRE_RELEASE","1.21.1-rc1,RELEASE_CANDIDATE","26.1-snapshot-1,SNAPSHOT"})
    void keepsReleaseChannelsSeparate(final String reported,final MinecraftCompatibilityPolicy.Channel channel) {
        assertEquals(channel,policy.parse(reported).orElseThrow().channel());
    }
}
