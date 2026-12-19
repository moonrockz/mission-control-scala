ThisBuild / scalaVersion := "3.9.0"
ThisBuild / organization := "io.github.moonrockz"
ThisBuild / version := "0.1.0-SNAPSHOT"

val kyoVersion = "1.0.0-RC7"

// Pin the portable RDF build until the modules are available as published artifacts.
val rdfBuild = uri(
  "https://github.com/moonrockz/rdf-scala.git#b05a77bb90b78b30bc07c0e6b0bd6d7056b6a33e"
)

lazy val root = project
  .enablePlugins(LaikaPlugin)
  .dependsOn(ProjectRef(rdfBuild, "queryJVM"), ProjectRef(rdfBuild, "rdf4j"))
  .in(file("."))
  .settings(
    name := "mission-control-scala",
    publish / skip := true,
    Compile / run / fork := true,
    Compile / mainClass := Some("moonrockz.missioncontrol.Main"),
    Test / fork := true,
    Test / testFrameworks += new TestFramework("kyo.test.runner.SbtFramework"),
    // Kyo RC7 emits an unused @nowarn from inline expansions under Scala 3.9.0.
    scalacOptions ++= Seq(
      "-deprecation",
      "-unchecked",
      "-Wunused:all",
      "-Wconf:msg=@nowarn annotation does not suppress any warnings:s",
      "-Werror"
    ),
    excludeDependencies += ExclusionRule(organization = "org.openjdk.jmh"),
    libraryDependencies ++= Seq(
      "io.getkyo" %% "kyo-core" % kyoVersion,
      "io.getkyo" %% "kyo-case-app" % kyoVersion,
      "io.github.moonrockz" %% "eventing-jsonl" % "0.7.0",
      "org.snakeyaml" % "snakeyaml-engine" % "2.10",
      "org.commonmark" % "commonmark-ext-gfm-tables" % "0.26.0",
      "org.eclipse.rdf4j" % "rdf4j-rio-turtle" % "5.2.2",
      "org.slf4j" % "slf4j-nop" % "2.0.17",
      "com.lihaoyi" %% "upickle" % "4.3.2",
      "io.getkyo" %% "kyo-test-runner" % kyoVersion % Test,
      "io.cucumber" %% "cucumber-scala" % "8.39.8" % Test
    )
  )

// Keep the runtime jars separate so RDF parsers retain their service registrations.
lazy val runtimeJars = taskKey[Seq[File]]("Collect JVM runtime libraries")
runtimeJars := Def.uncached {
  val converter = fileConverter.value
  val classpath =
    (Runtime / externalDependencyClasspath).value ++ (Compile / internalDependencyAsJars).value
  val jars = classpath.map(a => converter.toPath(a.data).toFile)
  require(jars.forall(_.isFile) && jars.map(_.getName).distinct.size == jars.size)
  jars
}
Compile / packageBin / packageOptions += Package.ManifestAttributes(
  "Class-Path" -> runtimeJars.value.map(f => "lib/" + f.getName).mkString(" ")
)
lazy val stage = taskKey[Unit]("Stage the local CLI under target/mission-control")
stage := Def.uncached {
  val output = baseDirectory.value / "target" / "mission-control"
  val runtime = runtimeJars.value
  val jar = fileConverter.value.toPath((Compile / packageBin).value).toFile
  IO.createDirectory(output / "lib")
  runtime.foreach(f => IO.copyFile(f, output / "lib" / f.getName))
  IO.copyFile(jar, output / "mission-control.jar")
}

Laika / target := baseDirectory.value / "target" / "docs"
laikaExtensions ++= Seq(laika.format.Markdown.GitHubFlavor, laika.config.SyntaxHighlighting)

// Preserve the relative links in docs/impact.md without copying the whole workspace.
laikaInputs := {
  import laika.ast.Path.Root
  val base = baseDirectory.value
  val assets = List(
    "examples/harbor-desk/.mission-control/dictionary/terms.ttl",
    "examples/harbor-desk/.mission-control/impact/live-chat.ttl",
    "src/test/resources/features/impact.feature",
    "examples/account/.mission-control/dictionary/terms.ttl",
    "examples/account/.mission-control/impact/planning.ttl",
    "examples/account/.mission-control/impact/evidence.ttl",
    "examples/account/scenarios/all-accounts.yaml",
    "examples/account/scenarios/publishing-only.yaml",
    "examples/account/.mission-control/impact/publishing.ttl"
  )
  val input = laika.io.model
    .InputTree[cats.effect.IO]
    .addFile((base / "README.md").getAbsolutePath, Root / "README.md")
    .addDirectory((base / "docs").getAbsolutePath, Root / "docs")
  assets.foldLeft(input) { (tree, file) =>
    tree.addFile((base / file).getAbsolutePath, laika.ast.Path.parse("/" + file))
  }
}
