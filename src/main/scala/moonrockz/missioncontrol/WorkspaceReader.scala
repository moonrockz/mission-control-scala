package moonrockz.missioncontrol

import java.io.ByteArrayInputStream
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.nio.file.{Files, LinkOption, Path}
import java.security.MessageDigest
import java.util.HexFormat
import kyo.{<, Sync}
import moonrockz.rdf.Graph
import moonrockz.rdf.rdf4j.Rdf4j
import org.eclipse.rdf4j.rio.{RDFFormat, Rio}
import scala.jdk.CollectionConverters.*
import scala.util.Using
import scala.util.control.NonFatal

object WorkspaceReader:
  private val folders = Vector(
    ".mission-control/dictionary" -> ".ttl",
    ".mission-control/impact" -> ".ttl",
    "kb" -> ".md"
  )
  private case class FileData(name: String, bytes: Array[Byte])

  def read(root: Path): Either[Problem, Workspace] < Sync = Sync.defer {
    try
      val files = snapshot(root)
      require(
        files.nonEmpty,
        s"No workspace inputs under $root"
      )
      val (markdown, turtle) = files.partition(_.name.endsWith(".md"))
      val graphs = turtle.map(f => f.name -> parse(f)).toMap
      val maps = RequirementMaps.read(markdown.map(f => f.name -> f.bytes).toMap, graphs)
      require(graphs.nonEmpty || maps.graphs.nonEmpty, "No local Turtle files or requirement maps")
      // Discovery reads all Markdown. Only maps and their endpoints contribute to this query.
      val inputs = graphs.keySet ++ maps.inputs
      val baseline = fingerprint(files.filter(file => inputs.contains(file.name)))
      val workspace = WorkspaceGraph.build(baseline, graphs ++ maps.graphs)
      if fingerprint(snapshot(root)) != fingerprint(files) then
        Left(Problem("Inputs changed during capture. Retry the comparison."))
      else Right(workspace)
    catch case NonFatal(e) => Left(Problem(Option(e.getMessage).getOrElse(e.getClass.getName)))
  }

  private def snapshot(root: Path): Vector[FileData] =
    val base = root.resolve(".mission-control")
    require(!Files.isSymbolicLink(base), s"Refusing symbolic link: $base")
    folders.flatMap { (folder, suffix) =>
      val dir = root.resolve(folder)
      if Files.notExists(dir, LinkOption.NOFOLLOW_LINKS) then Vector.empty
      else
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS), s"Expected a local folder: $dir")
        Using.resource(Files.walk(dir)) { paths =>
          val inputs = paths.iterator.asScala
            .filter { file =>
              require(!Files.isSymbolicLink(file), s"Refusing symbolic link: $file")
              file.getFileName.toString.endsWith(suffix)
            }
            .map { file =>
              val relative = root.relativize(file).iterator.asScala.mkString("/")
              (relative, file)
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

  private def parse(file: FileData): Graph =
    try
      val model = Rio.parse(new ByteArrayInputStream(file.bytes), RDFFormat.TURTLE)
      Rdf4j.fromStatements(model).toEither match
        case Right(data) => data.default
        case Left(error) => throw IllegalArgumentException(s"Invalid RDF term: $error")
    catch case NonFatal(e) => throw IllegalArgumentException(s"${file.name}: ${e.getMessage}", e)
