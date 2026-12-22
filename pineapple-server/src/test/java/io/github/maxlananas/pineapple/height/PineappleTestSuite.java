package io.github.maxlananas.pineapple.height;

import org.junit.platform.suite.api.ConfigurationParameter;
import org.junit.platform.suite.api.IncludeTags;
import org.junit.platform.suite.api.SelectPackages;
import org.junit.platform.suite.api.Suite;
import org.junit.platform.suite.api.SuiteDisplayName;

@Suite
@SuiteDisplayName("Test suite for tall worlds")
@IncludeTags("VanillaFeature")
@SelectPackages("io.github.maxlananas.pineapple")
@ConfigurationParameter(key = "TestSuite", value = "VanillaFeature")
public class PineappleTestSuite {
}
