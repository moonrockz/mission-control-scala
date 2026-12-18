package moonrockz.missioncontrol

import moonrockz.rdf.Iri

private final case class Scenario(
    id: String,
    revision: String,
    assumptions: Vector[String],
    condition: Id,
    at: Id
)

private enum Prediction:
  case Conflict, Preserved, Required, Unchanged, Unknown

private final case class Check(
    id: Id,
    subject: Option[Subject],
    route: Boolean,
    actors: Vector[Id],
    path: Vector[Dependency],
    allowsWithout: Boolean,
    previouslyRequired: Boolean,
    gap: Option[String]
)
private final case class Finding(
    check: Check,
    prediction: Prediction,
    path: Vector[Dependency],
    gap: Option[String]
)
private final case class Forecast(scenario: Scenario, target: Subject, findings: Vector[Finding])
private final case class Plan(
    baseline: String,
    condition: Subject,
    scope: Subject,
    checks: Vector[Check],
    forecasts: Vector[Forecast]
)

/** A condition flows from each explicitly constrained prerequisite to its dependents. The
  * expectation list is independent of the dependency paths so a missing path stays visible.
  */
private object Planning:
  def compare(
      workspace: Workspace,
      scenarios: Vector[Scenario],
      reassessing: Boolean = false
  ): Plan =
    require(
      scenarios.size == 2 && scenarios.map(_.id).distinct.size == 2,
      "Use two distinct scenario IDs"
    )
    val conditionId = scenarios.head.condition
    require(
      scenarios.forall(_.condition == conditionId),
      "Compare the same condition in both scenarios"
    )
    def lookup(id: Id): Subject = workspace.subjects.getOrElse(
      id,
      throw IllegalArgumentException(s"Unknown planning IRI: ${id.iri}")
    )
    val condition = lookup(conditionId)
    val properties = Set("scope", "accessRule", "route", "allowsWithout", "actor", "requires")
      .map(name => WorkspaceGraph.iri(WorkspaceGraph.ns + name))
    val links = workspace.dataset.named.valuesIterator
      .flatMap(_.triples)
      .filter(t => properties.contains(t.predicate))
      .toSet
      .groupMap(t => (t.subject, t.predicate))(_.obj)
    def ids(subject: Id, property: String): Vector[Id] =
      val key = (WorkspaceGraph.iri(subject.iri), WorkspaceGraph.iri(WorkspaceGraph.ns + property))
      links
        .getOrElse(key, Set.empty)
        .iterator
        .map {
          case value: Iri => Id(value.value)
          case _ => throw IllegalArgumentException(s"${subject.iri}: $property requires an IRI")
        }
        .toVector
        .sortBy(_.iri)
    val scope = ids(conditionId, "scope") match
      case Vector(one) => lookup(one)
      case _ => throw IllegalArgumentException(s"${conditionId.iri}: expected one planning scope")
    val access = ids(conditionId, "accessRule")
    val routes = ids(conditionId, "route")
    require(access.nonEmpty || routes.nonEmpty, "Specify at least one access rule or route")
    require(access.toSet.intersect(routes.toSet).isEmpty, "An access rule cannot also be a route")

    val baseline = workspace.conditionScope(scope)
    def paths(report: Report): Map[Id, Vector[Dependency]] =
      report.effects.map(e => e.subject.id -> e.path).toMap.updated(report.root.id, Vector.empty)
    val context = paths(baseline)
    val gaps = baseline.gaps.groupMap(_.subject)(_.reason)
    def unresolved(root: Id, path: Vector[Dependency]): Option[String] =
      (root +: path.map(_.subject)).collectFirst {
        case node if gaps.contains(node) => s"${node.iri}: ${gaps(node).mkString(", ")}"
      }

    def gapOnPath(id: Id): Option[String] =
      context.get(id) match
        case None =>
          unresolved(id, Vector.empty).orElse(
            Some(s"Missing dependency path from ${scope.id.iri} to ${id.iri}")
          )
        case Some(path) => unresolved(scope.id, path)

    // Requirements already in force are baseline facts, never a consequence of a proposal.
    val requires = WorkspaceGraph.iri(WorkspaceGraph.ns + "requires")
    val previous = links.keysIterator
      .collect {
        case (subject: Iri, `requires`)
            if ids(Id(subject.value), "requires").contains(conditionId) =>
          lookup(Id(subject.value))
      }
      .flatMap(root => paths(workspace.conditionScope(root)).keysIterator)
      .toSet
    def check(id: Id, route: Boolean): Check =
      val subject = workspace.subjects.get(id)
      val allows = ids(id, "allowsWithout").contains(conditionId)
      val gap =
        if subject.isEmpty then Some(s"Missing rule ${id.iri}")
        else if route && !subject.exists(_.route) then
          Some(s"Missing route declaration for ${id.iri}")
        else
          gapOnPath(id).orElse {
            if !route && !allows then
              Some(s"Missing access rule for ${id.iri} without ${conditionId.iri}")
            else if allows && previous(id) then
              Some("Baseline both permits and requires the condition")
            else None
          }
      Check(
        id,
        subject,
        route,
        ids(id, "actor"),
        context.getOrElse(id, Vector.empty),
        allows,
        previous(id),
        gap
      )
    val checks = access.map(check(_, false)) ++ routes.map(check(_, true))

    def evaluate(scenario: Scenario): Forecast =
      val target = lookup(scenario.at)
      require(
        context.contains(target.id),
        s"${target.id.iri} is outside the scope of ${conditionId.iri}"
      )
      require(
        reassessing || !previous(target.id),
        s"${target.id.iri} already requires ${conditionId.iri}"
      )
      val affected = paths(workspace.conditionScope(target))
      val newlyRequired = affected.keySet -- previous
      val findings = checks.map { c =>
        // The shortest path from the changed subject can differ from the baseline path.
        val gap = c.gap.orElse(affected.get(c.id).flatMap(path => unresolved(target.id, path)))
        val prediction =
          if gap.isDefined then Prediction.Unknown
          else if newlyRequired(c.id) then
            if c.allowsWithout then Prediction.Conflict else Prediction.Required
          else if c.allowsWithout then Prediction.Preserved
          else Prediction.Unchanged
        Finding(c, prediction, affected.getOrElse(c.id, Vector.empty), gap)
      }
      Forecast(scenario, target, findings)
    Plan(workspace.baseline, condition, scope, checks, scenarios.map(evaluate))
