package moonrockz.missioncontrol

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.security.MessageDigest
import java.util.HexFormat
import kyo.{<, Sync}
import org.eclipse.rdf4j.model.{IRI, Literal, Value}
import org.eclipse.rdf4j.model.vocabulary.{RDF, RDFS, SKOS}
import org.eclipse.rdf4j.rio.{RDFFormat, Rio}
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

object TurtleWorkspace:
  private val ns = "https://moonrockz.github.io/mission-control#"
  private val depends = ns + "depends-on"
  private val route = ns + "PublishingRoute"
  private val folders = Vector("dictionary", "impact")
  private case class Fact(subject: Id, predicate: String, value: Value, source: String)
  private case class FileData(name: String, bytes: Array[Byte])

  def read(root: Path): Either[Problem, Workspace] < Sync = Sync.defer {
    try
      val files = snapshot(root)
      require(
        files.nonEmpty,
        s"No local Turtle files under $root/.mission-control/{dictionary,impact}"
      )
      val baseline = fingerprint(files)
      val workspace = build(baseline, files.flatMap(parse))
      if fingerprint(snapshot(root)) != baseline then
        Left(Problem("Inputs changed during capture. Retry the comparison."))
      else Right(workspace)
    catch case NonFatal(e) => Left(Problem(Option(e.getMessage).getOrElse(e.getClass.getName)))
  }

  private def snapshot(root: Path): Vector[FileData] =
    val base = root.resolve(".mission-control")
    require(!Files.isSymbolicLink(base), s"Refusing symbolic link: $base")
    folders.flatMap { folder =>
      val dir = base.resolve(folder)
      if Files.notExists(dir, LinkOption.NOFOLLOW_LINKS) then Vector.empty
      else
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS), s"Expected a local folder: $dir")
        Using.resource(Files.walk(dir)) { paths =>
          val inputs = paths.iterator.asScala
            .filter { file =>
              require(!Files.isSymbolicLink(file), s"Refusing symbolic link: $file")
              file.getFileName.toString.endsWith(".ttl")
            }
            .map { file =>
              val relative = base.relativize(file).iterator.asScala.mkString("/")
              (s".mission-control/$relative", file)
            }
            .toVector
            .sortBy(_._1)
          inputs.map { (name, file) =>
            require(
              Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS),
              s"Expected a local file: $file"
            )
            FileData(name, Files.readAllBytes(file))
          }
        }
    }

  private def fingerprint(files: Vector[FileData]): String =
    val hash = MessageDigest.getInstance("SHA-256")
    def add(bytes: Array[Byte]): Unit =
      hash.update(ByteBuffer.allocate(4).putInt(bytes.length).array())
      hash.update(bytes)
    files.foreach { f => add(f.name.getBytes(UTF_8)); add(f.bytes) }
    "sha256:" + HexFormat.of.formatHex(hash.digest())

  private def parse(file: FileData): Vector[Fact] =
    try
      val model = Rio.parse(new ByteArrayInputStream(file.bytes), RDFFormat.TURTLE)
      model.asScala.iterator.map { st =>
        require(st.getSubject.isInstanceOf[IRI], "Use a stable subject IRI")
        Fact(Id(st.getSubject.stringValue), st.getPredicate.stringValue, st.getObject, file.name)
      }.toVector
    catch case NonFatal(e) => throw IllegalArgumentException(s"${file.name}: ${e.getMessage}", e)

  private def build(baseline: String, facts: Vector[Fact]): Workspace =
    val grouped = facts.groupBy(_.subject)
    def extensions(root: String, relation: String): Set[String] =
      val children =
        facts.filter(_.predicate == relation).groupMap(_.value.stringValue)(_.subject.iri)
      @annotation.tailrec
      def loop(frontier: Set[String], seen: Set[String]): Set[String] =
        if frontier.isEmpty then seen
        else
          val more = frontier.flatMap(children.getOrElse(_, Vector.empty)) -- seen
          loop(more, seen ++ more)
      loop(Set(root), Set(root))

    val dependencyTypes = extensions(depends, RDFS.SUBPROPERTYOF.stringValue)
    val routeTypes = extensions(route, RDFS.SUBCLASSOF.stringValue)
    val gaps = Vector.newBuilder[Gap]
    val edges = Vector.newBuilder[Dependency]
    val subjects = grouped.toVector
      .sortBy(_._1.iri)
      .map { (id, rows) =>
        def values(predicate: String) = rows.filter(_.predicate == predicate).map(_.value).distinct
        def iri(v: Value): Id =
          require(v.isInstanceOf[IRI], s"${id.iri}: expected an IRI, got $v")
          Id(v.stringValue)
        def single(predicate: String): Option[Value] =
          val vs = values(ns + predicate)
          require(vs.size <= 1, s"${id.iri}: conflicting values for $predicate")
          vs.headOption
        def text(predicate: String) =
          values(predicate).collect { case literal: Literal => literal.getLabel }.sorted.headOption
        val label =
          text(SKOS.PREF_LABEL.stringValue).orElse(text(RDFS.LABEL.stringValue)).getOrElse(id.iri)
        val roles = Role.values.toVector.flatMap { role =>
          val agents =
            values(ns + role.toString.toLowerCase(java.util.Locale.ROOT)).map(iri).sortBy(_.iri)
          Option.when(agents.nonEmpty)(role -> agents)
        }.toMap
        val observation = single("outcome").map { v =>
          val outcome = v.stringValue match
            case "passed" => Outcome.Passed
            case "failed" => Outcome.Failed
            case other    => throw IllegalArgumentException(s"${id.iri}: unknown outcome $other")
          val revision = single("revision").map(_.stringValue.trim).filter(_.nonEmpty)
          val evidence = single("evidence").map(iri)
          require(
            revision.isDefined && evidence.isDefined,
            s"${id.iri}: outcome requires revision and evidence"
          )
          Observation(outcome, revision.get, evidence.get)
        }
        rows.filter(row => dependencyTypes.contains(row.predicate)).foreach { row =>
          val target = iri(row.value)
          if grouped.contains(target) then
            edges += Dependency(id, Id(row.predicate), target, row.source)
          else gaps += Gap(id, s"Unresolved dependency ${target.iri}", row.source)
        }
        rows.filter(_.predicate == ns + "unresolvedTerm").foreach { row =>
          gaps += Gap(id, s"Missing concept link: ${row.value.stringValue}", row.source)
        }
        val isRoute = values(RDF.TYPE.stringValue).exists(v => routeTypes.contains(v.stringValue))
        id -> Subject(
          id,
          label,
          text(SKOS.DEFINITION.stringValue).orElse(text(RDFS.COMMENT.stringValue)),
          isRoute,
          observation,
          single("review").map(iri),
          roles,
          single("source").map(_.stringValue)
        )
      }
      .toMap
    Workspace(
      baseline,
      subjects,
      edges.result(),
      gaps.result().distinct.sortBy(g => (g.subject.iri, g.reason, g.source))
    )
