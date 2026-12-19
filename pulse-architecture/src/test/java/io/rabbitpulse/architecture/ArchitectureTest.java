package io.rabbitpulse.architecture;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.classes;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;
import static com.tngtech.archunit.library.dependencies.SlicesRuleDefinition.slices;
import static org.assertj.core.api.Assertions.assertThat;

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaClasses;
import com.tngtech.archunit.core.importer.ClassFileImporter;
import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import org.jspecify.annotations.NullMarked;
import org.junit.jupiter.api.Test;

/**
 * Constitution Article V as executable rules: deep modules with narrow, one-directional interfaces.
 */
class ArchitectureTest {

  static final JavaClasses PRODUCTION =
      new ClassFileImporter().withImportOption(ImportOption.Predefined.DO_NOT_INCLUDE_TESTS)
          .importPackages("io.rabbitpulse");

  static final String[] FRAMEWORKS = {
    "org.springframework..", "com.rabbitmq..", "org.slf4j..", "io.micrometer..", "de.codecentric.."
  };

  /** pulse-core is pure Java: no framework, no broker client, no logging library. */
  static final ArchRule CORE_IS_PURE =
      noClasses().that().resideInAPackage("io.rabbitpulse.core..")
          .should().dependOnClassesThat().resideInAnyPackage(FRAMEWORKS)
          .because("pulse-core hides the heartbeat protocol, not a framework (Art. V.2)");

  static final ArchRule API_DEPENDS_ON_NOTHING_ELSE =
      classes().that().resideInAPackage("io.rabbitpulse.core.api..")
          .should().onlyDependOnClassesThat()
          .resideInAnyPackage("java..", "org.jspecify..", "io.rabbitpulse.core.api..")
          .because("the API is the stable surface everybody sees");

  static final ArchRule SPI_ONLY_SEES_API =
      classes().that().resideInAPackage("io.rabbitpulse.core.spi..")
          .should().onlyDependOnClassesThat()
          .resideInAnyPackage("java..", "org.jspecify..", "io.rabbitpulse.core.api..",
              "io.rabbitpulse.core.spi..");

  static final ArchRule INTERNALS_STAY_INTERNAL =
      noClasses().that().resideOutsideOfPackages("io.rabbitpulse.core", "io.rabbitpulse.core.internal..")
          .should().dependOnClassesThat().resideInAPackage("io.rabbitpulse.core.internal..")
          .because("only the builder may wire the engine (Art. V.4)");

  static final ArchRule DEPENDENCIES_POINT_INWARD =
      noClasses().that().resideInAnyPackage("io.rabbitpulse.core..", "io.rabbitpulse.testkit..",
              "io.rabbitpulse.rabbitmq..")
          .should().dependOnClassesThat().resideInAnyPackage("io.rabbitpulse.spring..",
              "io.rabbitpulse.demo..", "io.rabbitpulse.visualizer..")
          .because("starter -> rabbitmq -> core; nothing depends on the starter (Art. V.3)");

  /** The visualizer draws the public model only: it cannot depend on how the engine works. */
  static final ArchRule VISUALIZER_SEES_ONLY_THE_API =
      classes().that().resideInAPackage("io.rabbitpulse.visualizer..")
          .should().onlyDependOnClassesThat()
          .resideInAnyPackage("java..", "org.jspecify..", "io.rabbitpulse.core.api..",
              "io.rabbitpulse.visualizer..");

  static final ArchRule ADAPTER_DOES_NOT_KNOW_TESTKIT =
      noClasses().that().resideInAPackage("io.rabbitpulse.rabbitmq..")
          .should().dependOnClassesThat().resideInAPackage("io.rabbitpulse.testkit..");

  static final ArchRule NO_CYCLES =
      slices().matching("io.rabbitpulse.(**)").should().beFreeOfCycles();

  static final ArchRule NO_CONSOLE_OR_JUL =
      noClasses().should().accessClassesThat().belongToAnyOf(java.util.logging.Logger.class)
          .orShould().accessField(System.class, "out").orShould().accessField(System.class, "err")
          .because("library code never writes to the console");

  static final ArchRule EVERY_PACKAGE_IS_NULL_MARKED =
      classes().should(new ArchCondition<>("live in a @NullMarked package") {
        @Override
        public void check(JavaClass c, ConditionEvents events) {
          boolean marked = c.getPackage().isAnnotatedWith(NullMarked.class);
          events.add(new SimpleConditionEvent(c, marked, c.getPackageName() + " @NullMarked"));
        }
      }).because("JSpecify + NullAway only protect what is @NullMarked");

  @Test
  void coreIsPure() {
    CORE_IS_PURE.check(PRODUCTION);
  }

  @Test
  void apiAndSpiAreNarrow() {
    API_DEPENDS_ON_NOTHING_ELSE.check(PRODUCTION);
    SPI_ONLY_SEES_API.check(PRODUCTION);
  }

  @Test
  void internalsStayInternal() {
    INTERNALS_STAY_INTERNAL.check(PRODUCTION);
  }

  @Test
  void dependenciesPointInward() {
    DEPENDENCIES_POINT_INWARD.check(PRODUCTION);
    ADAPTER_DOES_NOT_KNOW_TESTKIT.check(PRODUCTION);
  }

  @Test
  void visualizerSeesOnlyTheApi() {
    VISUALIZER_SEES_ONLY_THE_API.check(PRODUCTION);
  }

  @Test
  void noPackageCycles() {
    NO_CYCLES.check(PRODUCTION);
  }

  @Test
  void noConsoleOrJulLogging() {
    NO_CONSOLE_OR_JUL.check(PRODUCTION);
  }

  @Test
  void everyPackageIsNullMarked() {
    EVERY_PACKAGE_IS_NULL_MARKED.check(PRODUCTION);
  }

  @Test
  void theRulesBite() {
    JavaClasses bad = new ClassFileImporter()
        .importClasses(io.rabbitpulse.core.internal.ForbiddenFrameworkUse.class);
    assertThat(CORE_IS_PURE.evaluate(bad).hasViolation()).isTrue();
  }
}
