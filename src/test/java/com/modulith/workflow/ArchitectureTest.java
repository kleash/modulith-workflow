package com.modulith.workflow;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.library.dependencies.SlicesRuleDefinition;

@AnalyzeClasses(packages = "com.modulith.workflow", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

    @ArchTest
    static final com.tngtech.archunit.lang.ArchRule noPackageCyclesForCore =
            SlicesRuleDefinition.slices()
                    .matching("com.modulith.workflow.(platform|api|storage|alerts)..")
                    .should().beFreeOfCycles();
}
