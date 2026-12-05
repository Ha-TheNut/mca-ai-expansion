MCA AI Expansion: the text it sends to the AI
==============================================

full/       the normal wording (plain sentences)
condensed/  the same instructions as short keyword lists: fewer tokens, may answer a little worse

Pick one in config/mca_ai_expansion-common.toml: [brain] promptStyle = "full" or "condensed".
Files are read when the server starts (restart after editing).

Files are numbered in the order the parts appear in a villager's prompt:
  01-opening   who the villager is, greeting and event wrappers, language
  02-self      its state, personality, job, what it is doing, who it talks to
  03-rules     "how this works": rules sent with each reply (only those that fit the tools offered)
  04-tools     what each action (tool) does and what its arguments mean; also the group's tools
  05-group     talking to a whole group at once
  06-...       promises, quests, dates, following
  07-diary     the diary and the daily thoughts
  08-memories  rewriting a villager's lasting memories of a player
  09-background short lines villagers say on their own
  10-addons    other mods' features: instruments, addon concerns and options, emotion tags

Format
  ## some.key        starts an entry; the lines below it are its text
  lines are joined with spaces; an empty line starts a new paragraph; a line starting with "- " is a list item
  # comment          ignored
  {name}             filled in by the mod: keep these (only the ones the full text has)
  [[feel N kind]]    marks the mod reads back from replies: keep their exact form

A key missing from condensed/ uses the full/ text; a key missing everywhere uses the wording built into the mod,
so deleting a line or a file never breaks anything. The mod never overwrites these files: delete one to get
the mod's current version back (after an update with new text, delete the file to pick it up).
