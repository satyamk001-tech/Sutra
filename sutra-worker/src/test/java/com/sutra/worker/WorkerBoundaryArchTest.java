package com.sutra.worker;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "com.sutra", importOptions = ImportOption.DoNotIncludeTests.class)
public class WorkerBoundaryArchTest {

    @ArchTest
    static final ArchRule worker_must_stay_isolated_from_workflow_api_web_and_jpa =
            noClasses()
                    .that().resideInAPackage("com.sutra.worker..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "com.sutra.core.workflow..",
                            "..internal..",
                            "com.sutra.api..",
                            "org.springframework.web..",
                            "jakarta.persistence.."
                    );
}
