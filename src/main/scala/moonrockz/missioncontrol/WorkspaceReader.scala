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
  private case class FileData(folder: String, name: String, bytes: Array[Byte])

  def read(root: Path): Either[Problem, Workspace] < Sync = read(WorkspaceSources(root))

  private[missioncontrol] def read(sources: WorkspaceSources): Either[Problem, Workspace] < Sync =
    Sync.defer {
      try
        val files = snapshot(sources)
        require(files.nonEmpty, s"No workspace inputs under ${sources.root}")
        val (markdown, turtle) = files.partition(_.name.endsWith(".md"))
        val graphs = turtle.map(f => f.name -> parse(f)).toMap
        val dictionaries =
          graphs.removedAll(turtle.filter(_.folder == ".mission-control/impact").map(_.name))
        val maps = markdown.groupBy(_.folder).toVector.sortBy(_._1).map { (folder, docs) =>
          RequirementMaps.read(docs.map(f => f.name -> f.bytes).toMap, dictionaries, folder)
        }
        require(
          graphs.nonEmpty || maps.exists(_.graphs.nonEmpty),
          "No local Turtle files or requirement maps"
        )
        // Discovery reads all Markdown. Only maps and their endpoints contribute to this query.
        val inputs = graphs.keySet ++ maps.flatMap(_.inputs)
        val baseline = fingerprint(files.filter(file => inputs.contains(file.name)))
        val workspace = WorkspaceGraph.build(baseline, graphs ++ maps.flatMap(_.graphs))
        if fingerprint(snapshot(sources)) != fingerprint(files) then
          Left(Problem("Inputs changed during capture. Retry the comparison."))
        else Right(workspace)
      catch case NonFatal(e) => Left(Problem(Option(e.getMessage).getOrElse(e.getClass.getName)))
    }

  private def snapshot(sources: WorkspaceSources): Vector[FileData] =
    val base = sources.root.resolve(".mission-control")
    require(!Files.isSymbolicLink(base), s"Refusing symbolic link: $base")
    require(Files.isDirectory(sources.root), s"Expected a workspace folder: ${sources.root}")
    val active = sources.folders.filter { folder =>
      folder.explicit || !Files.notExists(folder.path, LinkOption.NOFOLLOW_LINKS)
    }
    val paths = active.map { folder =>
      val dir = folder.path
      require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS), s"Expected a local folder: $dir")
      dir.toRealPath()
    }
    for
      (path, index) <- paths.zipWithIndex
      other <- paths.take(index)
    do
      require(
        !path.startsWith(other) && !other.startsWith(path),
        s"Overlapping sources: $path and $other"
      )
    active.flatMap { folder =>
      val dir = folder.path
      Using.resource(Files.walk(dir)) { paths =>
        val inputs = paths.iterator.asScala
          .filter { file =>
            require(!Files.isSymbolicLink(file), s"Refusing symbolic link: $file")
            file != dir && file.getFileName.toString.endsWith(folder.suffix)
          }
          .map { file =>
            val relative = dir.relativize(file).iterator.asScala.mkString("/")
            (s"${folder.prefix}/$relative", file)
          }
          .toVector
          .sortBy(_._1)
        require(!folder.explicit || inputs.nonEmpty, s"No ${folder.suffix} inputs in $dir")
        inputs.map { (name, file) =>
          require(
            Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS),
            s"Expected a local file: $file"
          )
          FileData(folder.prefix, name, Files.readAllBytes(file))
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
