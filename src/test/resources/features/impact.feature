Feature: Explore a requirement change without editing the workspace
  @impact-1 @impact-2
  Scenario: Compare an account-wide change to a publication-only change
    Given the local Account example
    When I compare "urn:mc:vocab#Account" with "urn:demo:publish"
    Then only the account-wide scope includes reading and drafting
    And neither scope includes a banking dependency
    And the draft review is visible in the account-wide scope

  @impact-3 @impact-4
  Scenario: Find the evidence gap and responsible team
    Given the local Account example
    When I inspect "urn:demo:publish"
    Then one of two publishing routes has an observed passing result
    And the publishing team is responsible for the import gap

  @impact-1 @impact-2 @impact-6
  Scenario: Explore two verification policies on one baseline
    Given the local Account example
    When I plan verification for all accounts and for publishing only
    Then the account-wide forecast conflicts with reading and drafting
    And publication alone preserves both access rules
    And both forecasts require verification for both publishing routes
    And the import result is still missing in the baseline

  @impact-3
  Scenario: Decide which earlier results still apply
    Given the local Account example
    When I plan verification for all accounts and for publishing only
    Then only the publication alternative preserves the drafting review
    And both alternatives preserve the independent text check
    And the prior editor pass needs reassessment for each proposal
