package com.sutra.api;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "com.sutra", importOptions = ImportOption.DoNotIncludeTests.class)
public class ApiBoundaryArchTest {

    @ArchTest
    static final ArchRule api_must_not_access_core_internals_or_worker =
            noClasses()
                    .that().resideInAPackage("com.sutra.api..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.sutra.core..internal..",
                            "com.sutra.worker.."
                    );
}
