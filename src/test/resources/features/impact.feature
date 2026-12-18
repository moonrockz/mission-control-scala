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
