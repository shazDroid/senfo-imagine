# Human-style live run (direct Anthropic, Haiku 5.5 + Sonnet 5.5)

31 of 31 requests ended with a working result, spent 12.25 cents.

## 1. weather, casual

| Step | Result | ms | cents |
|---|---|---|---|
| “bro show me weather” | Weather [Chart,Column,Grid,Hero,Stat] | 136 | 0.00 |
| “wether in kathmandu tmrw?” | Kathmandu Tomorrow [Card,Column,Hero,Text] | 7165 | 0.08 |

## 2. chai spends, then restyle, then undo

| Step | Result | ms | cents |
|---|---|---|---|
| “make me smth to track how much i spend on chai every day” | Chai Tracker [Button,Card,Chart,Column,Grid,Hero,Input,List] | 6645 | 1.63 |
| “nah make it pink” | Chai Tracker [Button,Card,Chart,Column,Grid,Hero,Input,List] | 457 | 0.02 |
| “actually also show a weekly chart of it” | Chai Tracker [Button,Card,Chart,Column,Grid,Hero,Input,List] | 2216 | 0.05 |
| (undo) | Chai Tracker [Button,Card,Chart,Column,Grid,Hero,Input,List] | 13 | 0.00 |
| “ok put the chart back but as a line” | Chai Tracker [Button,Card,Chart,Column,Grid,Hero,Input,List] | 657 | 0.02 |

## 3. todo, change of mind

| Step | Result | ms | cents |
|---|---|---|---|
| “todo” | To-do [Button,Column,Hero,Input,List,Row,Toggle] | 54 | 0.00 |
| “add priority to each” | To-do [Button,Column,Hero,Input,List,Row,Text,Toggle] | 3925 | 0.05 |
| “no wait remove the priority thing and add due dates instead” | To-do [Button,Column,Hero,Input,List,Row,Text,Toggle] | 3824 | 0.06 |

## 4. vague

| Step | Result | ms | cents |
|---|---|---|---|
| “something fun” | Fun Zone [Button,Card,Column,Hero,Text] | 6185 | 0.92 |
| “idk im bored” | Bored Buster [Button,Card,Column,Hero,Row,Text] | 4874 | 0.77 |

## 5. kid lesson

| Step | Result | ms | cents |
|---|---|---|---|
| “my son is 6 teach him about dinosaurs pls” | Dino Friends [Card,Column,Flashcards,Hero,Quiz,Story] | 6985 | 1.25 |
| “make it more easy and add pictures emoji” | Dino Friends [Card,Column,Flashcards,Hero,Quiz,Row,Story,Text] | 5977 | 0.10 |

## 6. spanish, terse

| Step | Result | ms | cents |
|---|---|---|---|
| “spanish words 10” | Spanish Words [Card,Column,Flashcards,Hero,Text] | 2413 | 0.52 |
| “harder” | Spanish Words [Button,Card,Column,Flashcards,Hero,Text] | 5327 | 0.07 |

## 7. game, sloppy

| Step | Result | ms | cents |
|---|---|---|---|
| “game where frog jumps on lily pads tap to jump” | Lily Hop [Column,Game,Hero] game | 6986 | 1.36 |
| “make the frog faster lol” | Lily Hop [Column,Game,Hero] game | 5930 | 0.09 |

## 8. question, typos

| Step | Result | ms | cents |
|---|---|---|---|
| “wat is the diffrence btwn rice n quinoa” | Rice vs Quinoa [Button,Card,Column,Hero,Row,Text] | 5877 | 1.10 |
| “which one is better for weight loss” | Rice vs Quinoa [Button,Card,Column,Hero,Row,Text] | 2680 | 0.04 |

## 9. mixed language

| Step | Result | ms | cents |
|---|---|---|---|
| “mero monthly kharcha track garne app banaideu” | Mero Kharcha [Button,Card,Chart,Column,Hero,Input,List,Row] | 5928 | 1.02 |
| “add rent and food categories” | Mero Kharcha [Button,Card,Chart,Column,Hero,Input,List,Row] | 2714 | 0.04 |

## 10. cancel and redo

| Step | Result | ms | cents |
|---|---|---|---|
| “a big dashboard with my sleep, steps, water and mood” | Dashboard [Button,Card,Chips,Column,Grid,Hero,Input,Ring] | 4875 | 0.07 |
| (cancel) | Dashboard [Button,Card,Chips,Column,Grid,Hero,Input,Ring] | 202 | 0.00 |
| “just water then” | Dashboard [Button,Card,Column,Hero,Stat] | 2313 | 0.04 |

## 11. combine after making two

| Step | Result | ms | cents |
|---|---|---|---|
| “habit tracker for gym and reading” | Gym & Reading [Button,Card,Column,Hero,Input,List,Progress,Row] | 3269 | 0.05 |
| “expense tracker” | Month Spends [Button,Card,Chart,Chips,Column,Hero,Input,Row] | 53 | 0.00 |
| “put my habits and expenses on one screen” | Month Spends [Button,Card,Chart,Chips,Column,Hero,Input,List] | 2918 | 0.04 |

## 12. voice upgrade, casual

| Step | Result | ms | cents |
|---|---|---|---|
| “can u talk to me like out loud” | nothing on screen · notice: New ability: Talk out loud. 4 of 4 tests passed (reviewed). Undo it any time on the timeline. | 11458 | 1.90 |
| “say hello shahbaz” | nothing on screen · notice: New ability: Talk out loud. 4 of 4 tests passed (reviewed). Undo it any time on the timeline. | 1 | 0.00 |

Notices: New ability: Talk out loud. 4 of 4 tests passed (reviewed). Undo it any time on the timeline.

## 13. reminder

| Step | Result | ms | cents |
|---|---|---|---|
| “remind me to drink water every 2 hrs” | Water [Button,Column,Hero,Ring,Row,Stepper] | 2317 | 0.04 |

## 14. calculator typo then edit

| Step | Result | ms | cents |
|---|---|---|---|
| “calcultor” | Calculator [Button,Column,Hero,Row] | 4172 | 0.87 |
| “make the buttons bigger and add a % key” | Calculator [Button,Column,Hero,Row] | 3719 | 0.06 |

