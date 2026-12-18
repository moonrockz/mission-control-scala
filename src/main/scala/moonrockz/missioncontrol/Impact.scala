package moonrockz.missioncontrol

import scala.collection.mutable
import moonrockz.rdf.Dataset

/** Stable RDF identity. Labels are only for display and interactive selection. */
final case class Id(iri: String) derives CanEqual

enum Role:
  case Responsible, Accountable, Consulted, Informed

enum Outcome:
  case Passed, Failed

final case class Observation(outcome: Outcome, revision: String, evidence: Id)
final case class Dependency(subject: Id, predicate: Id, prerequisite: Id, source: String)
enum Trace:
  case Requirement, PlannedCheck
  case ImplementationClaim(revision: String, evidence: String, limits: Option[String])

final case class Subject(
    id: Id,
    label: String,
    definition: Option[String] = None,
    route: Boolean = false,
    observation: Option[Observation] = None,
    review: Option[Id] = None,
    roles: Map[Role, Vector[Id]] = Map.empty,
    source: Option[String] = None,
    trace: Option[Trace] = None,
    roleSources: Map[Role, Map[Id, Vector[String]]] = Map.empty
)

final case class Effect(subject: Subject, path: Vector[Dependency])
final case class Gap(subject: Id, reason: String, source: String)
final case class Report(root: Subject, effects: Vector[Effect], gaps: Vector[Gap]):
  val routes: Vector[Subject] = (root +: effects.map(_.subject)).filter(_.route)
  val observed: Int = routes.count(_.observation.isDefined)
  val passed: Int = routes.count(_.observation.exists(_.outcome == Outcome.Passed))

final case class Comparison(baseline: String, reports: Vector[Report]):
  def ids(report: Report): Set[Id] = report.effects.map(_.subject.id).toSet + report.root.id

final case class Problem(message: String, candidates: Vector[Subject] = Vector.empty)

/** Reverse traversal follows declared links only. It never equates matching labels. */
final class Workspace(
    val baseline: String,
    val dataset: Dataset,
    val subjects: Map[Id, Subject],
    edges: Vector[Dependency],
    dependencyPredicates: Set[Id],
    gaps: Vector[Gap]
):
  private val dependents = edges.distinct
    .groupBy(_.prerequisite)
    .view
    .mapValues(
      _.sortBy(e => (e.subject.iri, e.predicate.iri, e.source))
    )
    .toMap

  private lazy val requirements = edges
    .filter(e => dependencyPredicates(e.predicate))
    .groupMap(_.subject)(_.prerequisite)

  // A prior result depends on every prerequisite, including paths outside the shortest explanation.
  private[missioncontrol] def prerequisites(subject: Id): Set[Id] =
    val seen = mutable.Set(subject)
    val queue = mutable.Queue(subject)
    while queue.nonEmpty do
      requirements.getOrElse(queue.dequeue(), Vector.empty).foreach { id =>
        if seen.add(id) then queue.enqueue(id)
      }
    seen.toSet

  private def resolve(term: String): Either[Problem, Subject] =
    subjects.get(Id(term)) match
      case Some(subject) => Right(subject)
      case None          =>
        subjects.valuesIterator.filter(_.label == term).toVector.sortBy(_.id.iri) match
          case Vector(one) => Right(one)
          case Vector()    => Left(Problem(s"Unknown identifier or label: $term"))
          case candidates  => Left(Problem(s"Ambiguous label '$term'. Choose an IRI.", candidates))

  def compare(terms: Vector[String]): Either[Problem, Comparison] =
    terms
      .foldLeft[Either[Problem, Vector[Report]]](Right(Vector.empty)) { (result, term) =>
        for
          reports <- result
          subject <- resolve(term)
        yield reports :+ trace(subject)
      }
      .map(Comparison(baseline, _))

  /** Only actual prerequisites propagate a condition. Test coverage and evidence links do not. */
  private[missioncontrol] def conditionScope(root: Subject): Report =
    trace(root, edge => dependencyPredicates.contains(edge.predicate))

  private def trace(root: Subject, follow: Dependency => Boolean = _ => true): Report =
    // Enqueue each IRI once. A sorted breadth-first walk selects one reproducible
    // shortest explanation even in a cyclic graph with multiple routes.
    val firstVisit = mutable.Set(root.id)
    val queue = mutable.Queue((root.id, Vector.empty[Dependency]))
    val effects = Vector.newBuilder[Effect]
    while queue.nonEmpty do
      val (id, prefix) = queue.dequeue()
      dependents.getOrElse(id, Vector.empty).foreach { edge =>
        if follow(edge) && firstVisit.add(edge.subject) then
          val path = prefix :+ edge
          effects += Effect(subjects(edge.subject), path)
          queue.enqueue((edge.subject, path))
      }
    // A missing link may have disconnected a subject from this very root.
    // Keep workspace gaps separate from confirmed paths.
    Report(root, effects.result(), gaps)
