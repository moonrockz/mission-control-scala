package moonrockz.missioncontrol

import moonrockz.rdf.*
import moonrockz.rdf.query.TripleQuery
import java.net.URLEncoder
import java.nio.charset.StandardCharsets.UTF_8

private object WorkspaceGraph:
  val ns = "https://moonrockz.github.io/mission-control#"
  val rdfType = "http://www.w3.org/1999/02/22-rdf-syntax-ns#type"
  val rdfs = "http://www.w3.org/2000/01/rdf-schema#"
  val skos = "http://www.w3.org/2004/02/skos/core#"
  val relations = Vector("depends-on", "refines", "verifies", "satisfies")
  private val route = ns + "PublishingRoute"

  def iri(value: String): Iri =
    Iri.parse(value).getOrElse(throw IllegalArgumentException(s"Invalid IRI: $value"))

  // Local to one workspace snapshot. Never resolve these identifiers over the network.
  val workspaceBase = java.net.URI.create("https://moonrockz.github.io/mission-control/workspace/")
  def encode(segment: String): String = URLEncoder.encode(segment, UTF_8).replace("+", "%20")
  def document(path: String): Iri =
    iri(workspaceBase.toString + path.split("/").map(encode).mkString("/"))

  private case class Fact(subject: Id, predicate: String, value: Term, source: String)
  private def lexical(value: Term): String = value match
    case i: Iri       => i.value
    case l: Literal   => l.lexical
    case _: BlankNode => throw IllegalArgumentException("Expected a stable IRI or literal")

  def build(baseline: String, graphs: Map[String, Graph]): Workspace =
    val names: Map[Resource, String] = graphs.keysIterator.map(path => document(path) -> path).toMap
    val dataset = Dataset(named = names.map((key, path) => key -> graphs(path)))
    val facts = dataset.named.iterator.flatMap { (name, graph) =>
      val source = names(name)
      graph.triples.iterator.map {
        case Triple(id: Iri, predicate, value) => Fact(Id(id.value), predicate.value, value, source)
        case _ => throw IllegalArgumentException(s"$source: Use a stable subject IRI")
      }
    }.toVector
    val grouped = facts.groupBy(_.subject)
    val query = TripleQuery.inMemory(
      Graph(
        dataset.named.valuesIterator
          .flatMap(_.triples)
          .filter(t =>
            t.predicate.value == rdfs + "subPropertyOf" || t.predicate.value == rdfs + "subClassOf"
          )
          .toSet
      )
    )
    def extensions(root: String, relation: String): Set[String] =
      query.dependents(iri(root), iri(relation)).collect { case i: Iri => i.value } + root

    val byRelation =
      relations.map(name => name -> extensions(ns + name, rdfs + "subPropertyOf")).toMap
    val dependencyTypes = byRelation.valuesIterator.flatten.toSet
    val routeTypes = extensions(route, rdfs + "subClassOf")
    val gaps = Vector.newBuilder[Gap]
    val edges = Vector.newBuilder[Dependency]
    val subjects = grouped.toVector
      .sortBy(_._1.iri)
      .map { (id, rows) =>
        def values(predicate: String) = rows.filter(_.predicate == predicate).map(_.value).distinct
        def resource(v: Term): Id = v match
          case i: Iri => Id(i.value)
          case _      => throw IllegalArgumentException(s"${id.iri}: expected an IRI, got $v")
        def single(predicate: String): Option[Term] =
          val vs = values(ns + predicate)
          require(vs.size <= 1, s"${id.iri}: conflicting values for $predicate")
          vs.headOption
        def text(predicate: String) =
          val strings = rows.collect {
            case Fact(_, p, literal: Literal, source) if p == predicate => literal -> source
          }
          strings.groupBy(_._1.language.getOrElse("").toLowerCase(java.util.Locale.ROOT)).foreach {
            (language, entries) =>
              val sources = entries.map(_._2).distinct.sorted
              require(
                sources.size <= 1 || entries.map(_._1.lexical).distinct.size <= 1,
                s"${id.iri}: conflicting $predicate ($language) in ${sources.mkString(", ")}"
              )
          }
          strings.map(_._1.lexical).sorted.headOption
        val label =
          text(skos + "prefLabel").orElse(text(rdfs + "label")).getOrElse(id.iri)
        val roleSources = Role.values.toVector.flatMap { role =>
          val predicate = ns + role.toString.toLowerCase(java.util.Locale.ROOT)
          val agents = rows
            .filter(_.predicate == predicate)
            .groupMap(row => resource(row.value))(_.source)
            .map((agent, sources) => agent -> sources.distinct.sorted)
          Option.when(agents.nonEmpty)(role -> agents)
        }.toMap
        val roles = roleSources.map((role, agents) => role -> agents.keys.toVector.sortBy(_.iri))
        val observation = single("outcome").map { v =>
          val outcome = lexical(v) match
            case "passed" => Outcome.Passed
            case "failed" => Outcome.Failed
            case other    => throw IllegalArgumentException(s"${id.iri}: unknown outcome $other")
          val revision = single("revision").map(v => lexical(v).trim).filter(_.nonEmpty)
          val evidence = single("evidence").map(resource)
          require(
            revision.isDefined && evidence.isDefined,
            s"${id.iri}: outcome requires revision and evidence"
          )
          Observation(outcome, revision.get, evidence.get)
        }
        rows.filter(row => dependencyTypes.contains(row.predicate)).foreach { row =>
          val target = resource(row.value)
          if grouped.contains(target) then
            edges += Dependency(id, Id(row.predicate), target, row.source)
          else gaps += Gap(id, s"Unresolved dependency ${target.iri}", row.source)
        }
        rows.filter(_.predicate == ns + "unresolvedTerm").foreach { row =>
          gaps += Gap(id, s"Missing concept link: ${lexical(row.value)}", row.source)
        }
        val isRoute = values(rdfType).exists(v => routeTypes.contains(lexical(v)))
        def requiredText(predicate: String): String =
          single(predicate)
            .map(lexical)
            .filter(_.trim.nonEmpty)
            .getOrElse(throw IllegalArgumentException(s"${id.iri}: missing $predicate"))
        val trace = single("traceKind").map(lexical).map {
          case "requirement" => Trace.Requirement
          case "plan"        => Trace.PlannedCheck
          case "claim"       =>
            Trace.ImplementationClaim(
              requiredText("revision"),
              requiredText("evidenceRef"),
              single("limits").map(lexical)
            )
          case other => throw IllegalArgumentException(s"Unknown trace kind $other")
        }
        id -> Subject(
          id,
          label,
          text(skos + "definition").orElse(text(rdfs + "comment")),
          isRoute,
          observation,
          single("review").map(resource),
          roles,
          single("source").map(lexical),
          trace,
          roleSources
        )
      }
      .toMap
    Workspace(
      baseline,
      dataset,
      subjects,
      edges.result(),
      byRelation("depends-on").map(Id(_)),
      gaps.result().distinct.sortBy(g => (g.subject.iri, g.reason, g.source))
    )
