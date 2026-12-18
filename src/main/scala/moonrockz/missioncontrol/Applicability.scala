package moonrockz.missioncontrol

import java.nio.charset.StandardCharsets.UTF_8
import java.security.MessageDigest
import java.util.HexFormat
import moonrockz.rdf.{BlankNode, Iri, Literal, Term}

private enum Applicability:
  case Applies, Reassess, Missing, Unknown

private final case class InputComparison(
    subject: Id,
    recorded: Option[String],
    current: Option[String]
)

private final case class Assessment(
    subject: Id,
    label: String,
    reference: Option[Id],
    revision: Option[String],
    outcome: Option[Outcome],
    producer: Option[Id],
    accepted: Vector[Id],
    inputs: Vector[InputComparison],
    status: Applicability,
    reasons: Vector[String]
)

private final class PlanningFacts(workspace: Workspace):
  import WorkspaceGraph.ns
  private val facts = workspace.dataset.named.valuesIterator
    .flatMap(_.triples)
    .toSet
    .collect { case moonrockz.rdf.Triple(s: Iri, p, o) => (Id(s.value), p.value, o) }
    .groupBy(_._1)

  private def values(id: Id, name: String): Set[Term] =
    facts.getOrElse(id, Set.empty).collect { case (_, p, v) if p == ns + name => v }
  def requiring(condition: Id): Iterator[Id] =
    facts.keysIterator.filter(subject => ids(subject, "requires").contains(condition))

  def ids(id: Id, name: String): Vector[Id] =
    values(id, name).iterator
      .map {
        case i: Iri => Id(i.value)
        case _      => throw IllegalArgumentException(s"${id.iri}: expected an IRI for $name")
      }
      .toVector
      .sortBy(_.iri)
  def one(id: Id, name: String): Option[Id] =
    val all = ids(id, name)
    require(all.size <= 1, s"${id.iri}: conflicting values for $name")
    all.headOption
  def text(id: Id, name: String): Option[String] =
    val all = values(id, name)
    require(all.size <= 1, s"${id.iri}: conflicting values for $name")
    all.headOption.collect { case l: Literal if l.lexical.trim.nonEmpty => l.lexical }

  // Hash the actual RDF assertions for a subject, independent of file order and prefixes.
  // Acceptance is checked separately. Listing a sibling check cannot change this claim.
  private val excluded = Set("acceptsProducer", "relatedCheck", "route", "accessRule").map(ns + _)
  def digest(id: Id): Option[String] =
    val rows = facts
      .getOrElse(id, Set.empty)
      .iterator
      .filterNot(t => excluded(t._2))
      .map {
        case (_, p, i: Iri)     => ujson.Arr(id.iri, p, "iri", i.value).render()
        case (_, p, l: Literal) =>
          ujson
            .Arr(id.iri, p, "literal", l.lexical, l.datatype.value, l.language.getOrElse(""))
            .render()
        case (_, _, _: BlankNode) =>
          throw IllegalArgumentException(s"${id.iri}: expected stable evidence inputs")
      }
      .toVector
      .sorted
    Option.when(rows.nonEmpty) {
      "sha256:" + HexFormat.of.formatHex(
        MessageDigest.getInstance("SHA-256").digest(rows.mkString("\n").getBytes(UTF_8))
      )
    }

/** Local evidence declarations are assertions. This never authenticates a producer or approves
  * work.
  */
private final class EvidenceAssessment(
    workspace: Workspace,
    facts: PlanningFacts,
    condition: Id,
    checks: Vector[Check],
    gaps: Map[Id, Vector[String]]
):
  import facts.*

  private val scoped = checks.map(_.id).toSet
  private val selected = checks.collect {
    case c if c.route || c.subject.exists(s => s.review.isDefined || s.observation.isDefined) =>
      c.id
  }
  private val subjects = (selected ++ ids(condition, "relatedCheck")).distinct

  private def compareInputs(subject: Id, reference: Id): (Vector[InputComparison], Vector[String]) =
    val records = ids(reference, "recordedInput")
    val snapshots = records.map { record =>
      (record, one(record, "subject"), text(record, "digest"))
    }
    val missing = snapshots.collect { case (record, None, _) =>
      s"Missing input subject at ${record.iri}"
    }
    val identified = snapshots.collect { case (_, Some(key), hash) => key -> hash }
    val recorded = identified.toMap
    require(recorded.size == identified.size, s"${reference.iri}: duplicate recorded input")
    val current = workspace.prerequisites(subject) ++ Option.when(scoped(subject))(condition)
    val inputs = (current ++ recorded.keySet).toVector.sortBy(_.iri).map { id =>
      InputComparison(id, recorded.get(id).flatten, if current(id) then digest(id) else None)
    }
    inputs -> (missing ++ inputs.flatMap(i => gaps.getOrElse(i.subject, Vector.empty)))

  private val baseline = subjects.map { id =>
    val subject = workspace.subjects.get(id)
    val observation = subject.flatMap(_.observation)
    val review = subject.flatMap(_.review)
    val reference = review.orElse(observation.map(_.evidence))
    val revision = review.flatMap(text(_, "revision")).orElse(observation.map(_.revision))
    val producer = reference.flatMap(one(_, "producer"))
    val accepted = ids(id, "acceptsProducer")
    val (inputs, problems) =
      reference.map(compareInputs(id, _)).getOrElse(Vector.empty -> Vector.empty)
    val unknown = Vector.newBuilder[String]
    val reassess = Vector.newBuilder[String]
    unknown ++= problems
    reference.foreach { ref =>
      if review.isDefined && observation.isDefined then
        unknown += "Ambiguous review and observation"
      if revision.isEmpty then unknown += "Missing result revision"
      if producer.isEmpty then unknown += "Missing producer"
      if accepted.isEmpty then unknown += "No producer policy for this claim"
      else
        producer
          .filterNot(accepted.contains)
          .foreach(p => reassess += s"Policy does not accept ${p.iri}")
      one(ref, "forSubject") match
        case None                             => unknown += "Missing original subject"
        case Some(original) if original != id => reassess += s"Result concerns ${original.iri}"
        case _                                => ()
      inputs.foreach { input =>
        val name = input.subject.iri
        if input.current.isEmpty then
          unknown += s"Input unavailable or outside current scope: $name"
        else if input.recorded.isEmpty then unknown += s"No recorded input for $name"
        else if input.recorded != input.current then reassess += s"Input changed: $name"
      }
    }
    val missing = unknown.result().distinct
    val differences = reassess.result().distinct
    val (status, reasons) =
      if reference.isEmpty then Applicability.Missing -> Vector("No prior result for this claim")
      else if missing.nonEmpty then Applicability.Unknown -> (missing ++ differences)
      else if differences.nonEmpty then Applicability.Reassess -> differences
      else Applicability.Applies -> Vector("Recorded inputs match and policy accepts the producer")
    Assessment(
      id,
      subject.fold(id.iri)(_.label),
      reference,
      revision,
      observation.map(_.outcome),
      producer,
      accepted,
      inputs,
      status,
      reasons
    )
  }

  def assess(findings: Vector[Finding], changed: Set[Id]): Vector[Assessment] =
    val unresolved = findings.flatMap(f => f.gap.map(f.check.id -> _)).toMap
    baseline.map { result =>
      val affected = result.inputs.collect {
        case input if changed(input.subject) => s"Proposal changes ${input.subject.iri}"
      }
      val gap = unresolved.get(result.subject)
      if result.status == Applicability.Missing || (affected.isEmpty && gap.isEmpty) then result
      else
        val status = if gap.isDefined || result.status == Applicability.Unknown then
          Applicability.Unknown
        else Applicability.Reassess
        val prior = if result.status == Applicability.Applies then Vector.empty else result.reasons
        result.copy(status = status, reasons = (prior ++ gap ++ affected).distinct)
    }
