package com.sutra.contracts;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

@AnalyzeClasses(packages = "com.sutra.contracts", importOptions = ImportOption.DoNotIncludeTests.class)
public class ContractsArchitectureTest {

    @ArchTest
    static final ArchRule contracts_must_not_depend_on_frameworks_or_downstream_modules =
            noClasses()
                    .that().resideInAPackage("com.sutra.contracts..")
                    .should().dependOnClassesThat().resideInAnyPackage(
                            "org.springframework..",
                            "jakarta.persistence..",
                            "org.hibernate..",
                            "tools.jackson..",
                            "com.fasterxml.jackson..",
                            "org.postgresql..",
                            "com.sutra.core..",
                            "com.sutra.api..",
                            "com.sutra.worker.."
                    );

    @ArchTest
    static final ArchRule contracts_must_only_depend_on_java_and_self =
            classes()
                    .that().resideInAPackage("com.sutra.contracts..")
                    .should().onlyDependOnClassesThat().resideInAnyPackage(
                            "java..",
                            "com.sutra.contracts.."
                    );
}
