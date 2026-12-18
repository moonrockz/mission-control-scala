package moonrockz.missioncontrol

import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets.UTF_8
import java.net.URI
import moonrockz.rdf.*
import moonrockz.rdf.query.TripleQuery
import org.commonmark.ext.gfm.tables.{TableBlock, TablesExtension}
import org.commonmark.node.{Heading, Link, Node, OrderedList, Text}
import org.commonmark.parser.Parser
import org.snakeyaml.engine.v2.api.{Load, LoadSettings}
import org.snakeyaml.engine.v2.schema.FailsafeSchema
import scala.jdk.CollectionConverters.*
import scala.util.control.NonFatal

/** Import explicit maps only. A mention in prose or a code fence cannot create a relationship. */
private object RequirementMaps:
  import WorkspaceGraph.*

  private val yaml = LoadSettings.builder().setSchema(new FailsafeSchema()).build()
  private val markdown =
    Parser.builder().extensions(java.util.List.of(TablesExtension.create())).build()
  private val headingId = """(?:Functional|Non-functional) requirement: (\S+)(?: .*)?""".r
  private val caseId = """(?i)(?:.*,\s*)?case (\d+)""".r
  private val requirementId = """[A-Za-z][A-Za-z0-9]*(?:-[A-Za-z0-9]+)*-[0-9]+""".r

  private def children(n: Node): Vector[Node] =
    Iterator.iterate(n.getFirstChild)(_.getNext).takeWhile(_ != null).toVector

  private def text(n: Node): String = n match
    case t: Text => t.getLiteral
    case _       => children(n).map(text).mkString.trim

  private def rows(block: TableBlock): Vector[Vector[Node]] =
    children(block).flatMap(children).map(children)

  private case class Document(path: String, fields: Map[String, String], body: String):
    def kind: String = fields.getOrElse("type", "")
    def required(field: String): String =
      fields.getOrElse(field, throw IllegalArgumentException(s"$path: missing $field"))
    private lazy val blocks = children(markdown.parse(body))
    def section(name: String): Vector[Node] =
      blocks
        .dropWhile {
          case h: Heading => h.getLevel != 2 || text(h) != name
          case _          => true
        }
        .drop(1)
        .takeWhile {
          case h: Heading => h.getLevel > 2
          case _          => true
        }

    lazy val requirements: Set[String] = kind match
      case "Requirement" => Set(required("id"))
      case "PRD" | "ERD" =>
        section("Requirements").flatMap {
          case h: Heading =>
            text(h) match
              case headingId(id) => Vector(id)
              case _             => Vector.empty
          case t: TableBlock =>
            rows(t).drop(1).collect {
              case Vector(id, category, spec)
                  if Set("Functional", "Non-functional").exists(
                    _.equalsIgnoreCase(text(category))
                  ) && text(spec).nonEmpty =>
                text(id)
            }
          case _ => Vector.empty
        }.toSet
      case _ => Set.empty

    lazy val cases: Set[Int] = section("Cases")
      .collect { case list: OrderedList =>
        val first = list.getMarkerStartNumber.intValue()
        children(list).indices.map(_ + first)
      }
      .flatten
      .toSet

  private def parse(path: String, bytes: Array[Byte]): Document =
    val input = UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString.replace("\r\n", "\n")
    if !input.startsWith("---\n") then Document(path, Map.empty, input)
    else
      val end = input.indexOf("\n---\n", 3)
      require(end >= 3, "unclosed front matter")
      if end == 3 then return Document(path, Map.empty, input.substring(end + 5))
      val fields = new Load(yaml).loadFromString(input.substring(4, end)) match
        case data: java.util.Map[?, ?] =>
          data.asScala.iterator.collect {
            case (k: String, v: String) if v.trim.nonEmpty => k -> v.trim
          }.toMap
        case _ => Map.empty[String, String]
      Document(path, fields, input.substring(end + 5))

  private case class Endpoint(doc: Document, label: String):
    val id: Iri = iri(document(doc.path).value + "#" + encode(label))
    def facts(kind: String): Set[Triple] = Set(
      Triple(id, iri(rdfs + "label"), Literal.text(label)),
      Triple(id, iri(ns + "source"), Literal.text(doc.path)),
      Triple(id, iri(ns + "traceKind"), Literal.text(kind))
    )
    def requirement: Set[Triple] =
      require(
        requirementId.matches(label) && doc.requirements.contains(label),
        s"${doc.path}: undeclared requirement $label"
      )
      facts("requirement")
    def source(relation: String): Set[Triple] = relation match
      case "refines" | "depends-on" => requirement
      case "verifies"               =>
        require(doc.kind == "Test Plan", s"${doc.path}: expected a Test Plan")
        label match
          case caseId(n) => require(doc.cases.contains(n.toInt), s"${doc.path}: missing $label")
          case _         =>
            throw IllegalArgumentException(s"${doc.path}: expected a numbered case, got $label")
        facts("plan")
      case "satisfies" =>
        require(
          doc.kind == "Implementation evidence",
          s"${doc.path}: expected Implementation evidence"
        )
        facts("claim") ++ Set(
          Triple(id, iri(ns + "revision"), Literal.text(doc.required("revision"))),
          Triple(id, iri(ns + "evidenceRef"), Literal.text(doc.required("evidence_ref")))
        ) ++ doc.fields.get("limits").map(v => Triple(id, iri(ns + "limits"), Literal.text(v)))
      case _ => throw IllegalArgumentException(s"Unsupported relationship $relation")

  private def endpoint(
      map: Document,
      cell: Node,
      docs: Map[String, Document],
      folder: String
  ): Endpoint =
    val link = children(cell) match
      case Vector(link: Link) if text(link).nonEmpty => link
      case _                                         =>
        throw IllegalArgumentException(s"Expected a single labeled document link: ${text(cell)}")
    val ref = URI.create(link.getDestination)
    require(
      !ref.isAbsolute && ref.getAuthority == null && !ref.getPath.startsWith(
        "/"
      ) && ref.getQuery == null && ref.getFragment == null,
      s"Expected a relative Markdown path: $ref"
    )
    // Only look up previously captured documents. No filesystem reads or network requests.
    val resolved = URI.create(document(map.path).value).resolve(ref)
    require(
      resolved.getPath.startsWith(workspaceBase.getPath + folder + "/"),
      s"Outside $folder/: $ref"
    )
    val path = resolved.getPath.stripPrefix(workspaceBase.getPath)
    val doc = docs.getOrElse(path, throw IllegalArgumentException(s"Missing local document: $ref"))
    Endpoint(doc, text(link))

  final case class Projection(graphs: Map[String, Graph], inputs: Set[String])

  def read(
      files: Map[String, Array[Byte]],
      dictionaries: Map[String, Graph],
      folder: String
  ): Projection =
    val docs = files.toVector
      .sortBy(_._1)
      .map { (path, bytes) =>
        try path -> parse(path, bytes)
        catch case NonFatal(e) => throw IllegalArgumentException(s"$path: ${e.getMessage}", e)
      }
      .toMap
    val dictionary = Graph(dictionaries.valuesIterator.flatMap(_.triples).toSet)
    val query = TripleQuery.inMemory(dictionary)
    val parents = relations
      .flatMap { relation =>
        val name = iri(ns + relation)
        (query.dependents(name, iri(rdfs + "subPropertyOf")) + name).map(_ -> relation)
      }
      .groupMap(_._1)(_._2)
    val properties = dictionary.triples.collect {
      case Triple(property, predicate, obj)
          if predicate == iri(rdfType) && obj == iri(
            "http://www.w3.org/1999/02/22-rdf-syntax-ns#Property"
          ) =>
        property
    }.toSet

    val maps = docs.valuesIterator
      .filter(_.kind == "Requirement map")
      .toVector
      .sortBy(_.path)
      .map { map =>
        val tables = map.section("Relationships").collect { case t: TableBlock => rows(t) }
        val entries = tables.flatMap { table =>
          require(
            table.headOption.exists(_.map(text) == Vector("Source", "Relation", "Target")),
            s"${map.path}: expected Source, Relation, Target"
          )
          table.drop(1)
        }
        require(entries.nonEmpty, s"${map.path}: missing Relationships rows")
        val triples = entries.zipWithIndex.flatMap { (cells, index) =>
          try
            require(cells.size == 3, "Expected three relationship cells")
            val from = endpoint(map, cells.head, docs, folder)
            val relation = text(cells(1))
            val to = endpoint(map, cells.last, docs, folder)
            val predicate = iri(ns + relation)
            require(properties.contains(predicate), s"Undeclared dictionary property: $relation")
            require(from.id != to.id, s"Self-reference: ${from.label}")
            val kinds = parents.getOrElse(predicate, Vector.empty)
            require(kinds.size == 1, s"Expected one supported relationship type for $relation")
            from.source(kinds.head) ++ to.requirement + Triple(from.id, predicate, to.id)
          catch
            case NonFatal(e) =>
              throw IllegalArgumentException(
                s"${map.path} relationship ${index + 1}: ${e.getMessage}",
                e
              )
        }
        map.path -> Graph(triples.toSet)
      }
      .toMap
    val sources = maps.valuesIterator.flatMap(_.triples).collect {
      case Triple(_, predicate, value: Literal) if predicate == iri(ns + "source") => value.lexical
    }
    Projection(maps, maps.keySet ++ sources)
