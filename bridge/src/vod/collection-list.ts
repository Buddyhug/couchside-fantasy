/**
 * The collections under the TV's search bar, in the order they show (docs/bridge-api.md, GET /vod/collections):
 * what each one asks TMDB for. TMDB's numbers are used for its genres, studios, networks and streaming
 * services. Its keywords are written by name, and looked up once.
 */

/** What a collection asks TMDB's discover for. */
export type Discover = {
  params?: Record<string, string>;
  /** Any of these TMDB keywords. One TMDB doesn't have is passed over; with none of them there's nothing to ask. */
  keywords?: string[];
  /** Pages of 20 titles. */
  pages?: number;
};

/** What a collection's titles are ordered by, the most first. Votes put the best known first. */
export type Order = 'votes' | 'average' | 'revenue';

export type CollectionSpec = {
  id: string;
  title: string;
  /** The color its picture is washed in. */
  tint: string;
  order?: Order;
  movie?: Discover;
  tv?: Discover;
  /** Titles its keywords or genres bring that nobody would look for in it, by how their names start. */
  leaveOut?: string[];
  /** Movies by name and year, instead of a question: awards aren't something TMDB can be asked for. */
  films?: readonly (readonly [title: string, year: number])[];
  /** The months it's shown in, 1 to 12. It comes first then. */
  months?: number[];
  /** Which titles a streaming service has comes from JustWatch, who must be named with it (TMDB's terms). */
  justWatch?: boolean;
};

/** Every feature film nominated at the 98th Academy Awards (March 2026), the most nominated first. */
const OSCARS_2026 = [
  ['One Battle After Another', 2025], ['Sinners', 2025], ['Sentimental Value', 2025], ['Frankenstein', 2025], ['Marty Supreme', 2025],
  ['Hamnet', 2025], ['Bugonia', 2025], ['F1', 2025], ['The Secret Agent', 2025], ['Train Dreams', 2025], ['Avatar: Fire and Ash', 2025],
  ['KPop Demon Hunters', 2025], ['Blue Moon', 2025], ['Sirāt', 2025], ['It Was Just an Accident', 2025], ['Weapons', 2025],
  ['Mr. Nobody Against Putin', 2025], ['Zootopia 2', 2025], ['Elio', 2025], ['Arco', 2025], ['Little Amélie or the Character of Rain', 2025],
  ["If I Had Legs I'd Kick You", 2025], ['The Voice of Hind Rajab', 2025], ['The Smashing Machine', 2025], ['Jurassic World Rebirth', 2025],
  ['The Lost Bus', 2025], ['Kokuho', 2025], ['The Ugly Stepsister', 2025], ['The Perfect Neighbor', 2025], ['The Alabama Solution', 2025],
  ['Come See Me in the Good Light', 2025], ['Cutting Through Rocks', 2025], ['Diane Warren: Relentless', 2025], ['Highest 2 Lowest', 2025], ['Viva Verdi!', 2025],
] as const;

/** Every winner of the Academy Award for Best Picture, by the year the movie came out, the latest first. */
const BEST_PICTURE = [
  ['One Battle After Another', 2025], ['Anora', 2024], ['Oppenheimer', 2023], ['Everything Everywhere All at Once', 2022], ['CODA', 2021], ['Nomadland', 2020],
  ['Parasite', 2019], ['Green Book', 2018], ['The Shape of Water', 2017], ['Moonlight', 2016], ['Spotlight', 2015],
  ['Birdman or (The Unexpected Virtue of Ignorance)', 2014], ['12 Years a Slave', 2013], ['Argo', 2012], ['The Artist', 2011], ["The King's Speech", 2010],
  ['The Hurt Locker', 2009], ['Slumdog Millionaire', 2008], ['No Country for Old Men', 2007], ['The Departed', 2006], ['Crash', 2005],
  ['Million Dollar Baby', 2004], ['The Lord of the Rings: The Return of the King', 2003], ['Chicago', 2002], ['A Beautiful Mind', 2001], ['Gladiator', 2000],
  ['American Beauty', 1999], ['Shakespeare in Love', 1998], ['Titanic', 1997], ['The English Patient', 1996], ['Braveheart', 1995],
  ['Forrest Gump', 1994], ["Schindler's List", 1993], ['Unforgiven', 1992], ['The Silence of the Lambs', 1991], ['Dances with Wolves', 1990],
  ['Driving Miss Daisy', 1989], ['Rain Man', 1988], ['The Last Emperor', 1987], ['Platoon', 1986], ['Out of Africa', 1985],
  ['Amadeus', 1984], ['Terms of Endearment', 1983], ['Gandhi', 1982], ['Chariots of Fire', 1981], ['Ordinary People', 1980],
  ['Kramer vs. Kramer', 1979], ['The Deer Hunter', 1978], ['Annie Hall', 1977], ['Rocky', 1976], ["One Flew Over the Cuckoo's Nest", 1975],
  ['The Godfather Part II', 1974], ['The Sting', 1973], ['The Godfather', 1972], ['The French Connection', 1971], ['Patton', 1970],
  ['Midnight Cowboy', 1969], ['Oliver!', 1968], ['In the Heat of the Night', 1967], ['A Man for All Seasons', 1966], ['The Sound of Music', 1965],
  ['My Fair Lady', 1964], ['Tom Jones', 1963], ['Lawrence of Arabia', 1962], ['West Side Story', 1961], ['The Apartment', 1960],
  ['Ben-Hur', 1959], ['Gigi', 1958], ['The Bridge on the River Kwai', 1957], ['Around the World in Eighty Days', 1956], ['Marty', 1955],
  ['On the Waterfront', 1954], ['From Here to Eternity', 1953], ['The Greatest Show on Earth', 1952], ['An American in Paris', 1951], ['All About Eve', 1950],
  ["All the King's Men", 1949], ['Hamlet', 1948], ["Gentleman's Agreement", 1947], ['The Best Years of Our Lives', 1946], ['The Lost Weekend', 1945],
  ['Going My Way', 1944], ['Casablanca', 1943], ['Mrs. Miniver', 1942], ['How Green Was My Valley', 1941], ['Rebecca', 1940],
  ['Gone with the Wind', 1939], ["You Can't Take It with You", 1938], ['The Life of Emile Zola', 1937], ['The Great Ziegfeld', 1936], ['Mutiny on the Bounty', 1935],
  ['It Happened One Night', 1934], ['Cavalcade', 1933], ['Grand Hotel', 1932], ['Cimarron', 1931], ['All Quiet on the Western Front', 1930],
  ['The Broadway Melody', 1929], ['Wings', 1927],
] as const;

/** What a US subscription to a streaming service has, by TMDB's number for the service. */
const streaming = (id: string, title: string, tint: string, provider: string): CollectionSpec => {
  const params = { watch_region: 'US', with_watch_providers: provider, with_watch_monetization_types: 'flatrate' };
  return { id, title, tint, movie: { params, pages: 8 }, tv: { params, pages: 6 }, justWatch: true };
};

export const COLLECTIONS: readonly CollectionSpec[] = [
  { id: 'christmas', title: 'Christmas Movies', tint: '#7d1f26', leaveOut: ['Cast Away'], months: [11, 12], movie: { keywords: ['christmas'], pages: 8 } },
  // `$year-ago` is the date a year before today.
  { id: 'box-office', title: 'Box Office Hits', tint: '#4b1f6e', order: 'revenue', movie: { params: { sort_by: 'revenue.desc', 'primary_release_date.gte': '$year-ago' }, pages: 5 } },
  { id: 'oscars-2026', title: 'Oscars 2026', tint: '#7a5a16', films: OSCARS_2026 },
  { id: 'best-picture', title: 'Best Picture Winners', tint: '#6d3a1c', films: BEST_PICTURE },
  { id: 'top-rated', title: 'Highest Rated', tint: '#1d4f63', order: 'average', movie: { params: { 'vote_count.gte': '4000' }, pages: 6 }, tv: { params: { 'vote_count.gte': '1500' }, pages: 3 } },
  { id: 'golden-age', title: 'Timeless Classics', tint: '#4a3f35', movie: { params: { 'primary_release_date.lte': '1984-12-31', 'vote_average.gte': '7' }, pages: 8 } },

  streaming('netflix', 'On Netflix', '#7a1018', '8'),
  streaming('disney-plus', 'On Disney+', '#123a78', '337'),
  streaming('hbo-max', 'On HBO Max', '#4a2380', '1899'),
  streaming('prime-video', 'On Prime Video', '#0f5a80', '9'),
  streaming('apple-tv', 'On Apple TV+', '#3a3d45', '350'),
  { id: 'hbo', title: 'The Best of HBO', tint: '#55401f', tv: { params: { with_networks: '49' }, pages: 5 } },

  { id: 'superheroes', title: 'Capes & Superpowers', tint: '#8a2a1f', movie: { keywords: ['superhero'] }, tv: { keywords: ['superhero'] } },
  { id: 'marvel', title: 'Marvel Studios', tint: '#8c1620', movie: { params: { with_companies: '420' }, pages: 4 }, tv: { params: { with_companies: '420' }, pages: 2 } },
  { id: 'villains', title: 'Great Villains', tint: '#2b1c3f', leaveOut: ['Coco', 'The Green Mile', 'Up'], movie: { keywords: ['supervillain', 'villain', 'psychopath', 'criminal mastermind'] } },
  { id: 'fantasy', title: 'Swords & Dragons', tint: '#6b4a24', leaveOut: ['Harry Potter'], movie: { params: { with_genres: '14' }, keywords: ['dragon', 'sword', 'sword and sorcery', 'sword fight', 'high fantasy'] }, tv: { keywords: ['dragon', 'sword and sorcery', 'high fantasy'] } },
  { id: 'magic', title: 'Magic & Wonder', tint: '#5a3a96', leaveOut: ['Riverdale', 'Avengers'], movie: { keywords: ['magic', 'witch', 'wizard', 'fairy tale', 'sorcery'] }, tv: { keywords: ['magic', 'witch', 'wizard'] } },
  { id: 'space', title: 'Out in Space', tint: '#1b2a5e', leaveOut: ['Avengers'], movie: { params: { with_genres: '878' }, keywords: ['space', 'spacecraft', 'outer space', 'space travel', 'space opera', 'alien planet'] }, tv: { keywords: ['space', 'spacecraft', 'outer space', 'space opera', 'space travel'] } },
  { id: 'twists', title: 'Mind Benders', tint: '#1c5a58', leaveOut: ['Spider-Man'], movie: { params: { without_genres: '16,10751,35', 'vote_average.gte': '6.5' }, keywords: ['plot twist', 'mind-bending', 'time loop', 'surreal', 'simulated reality', 'parallel universe', 'nonlinear timeline', 'unreliable narrator', 'surrealism', 'psychological thriller'] } },

  { id: 'spies', title: 'Spies & Secrets', tint: '#2f3640', leaveOut: ['Inception', 'Despicable Me'], movie: { keywords: ['spy', 'espionage', 'secret agent', 'cia', 'mi6', 'spy thriller'] }, tv: { keywords: ['spy', 'espionage', 'secret agent', 'cia', 'spy thriller'] } },
  { id: 'heists', title: 'Heists & Cons', tint: '#234a3a', leaveOut: ['Fantastic Beasts'], movie: { keywords: ['heist', 'bank robbery', 'con artist', 'con man', 'robbery', 'caper'] }, tv: { keywords: ['heist', 'con artist', 'con man'] } },
  { id: 'true-crime', title: 'True Crime', tint: '#5a1f28', leaveOut: ['Manhattan'], movie: { keywords: ['true crime'], pages: 5 }, tv: { keywords: ['true crime'], pages: 5 } },
  { id: 'martial-arts', title: 'Martial Arts', tint: '#7a2f18', leaveOut: ['Big Hero 6', 'Batman Begins'], movie: { keywords: ['martial arts', 'kung fu', 'karate', 'samurai', 'ninja'] } },
  { id: 'war', title: 'War Stories', tint: '#48472f', movie: { params: { with_genres: '10752' } } },
  { id: 'westerns', title: 'Westerns', tint: '#7a4a22', movie: { params: { with_genres: '37' } }, tv: { params: { with_genres: '37' } } },

  { id: 'rom-coms', title: 'Rom-Coms', tint: '#8a3a56', movie: { params: { with_genres: '10749,35', without_genres: '16,28,878' }, keywords: ['romcom', 'romantic comedy'] } },
  { id: 'silly', title: 'Gloriously Silly', tint: '#4d7a2a', movie: { params: { with_genres: '35' }, keywords: ['spoof', 'parody', 'slapstick', 'slapstick comedy', 'stupidity', 'buddy comedy', 'absurdism'] } },
  { id: 'stand-up', title: 'Stand-Up Specials', tint: '#5c4630', movie: { params: { 'vote_count.gte': '5' }, keywords: ['stand-up comedy'] }, tv: { params: { 'vote_count.gte': '5' }, keywords: ['stand-up comedy'], pages: 2 } },
  { id: 'horror', title: 'Fright Night', tint: '#1b2133', movie: { params: { with_genres: '27' }, pages: 10 }, tv: { keywords: ['horror'] } },
  { id: 'paranormal', title: 'Ghosts & Hauntings', tint: '#2a4654', leaveOut: ['The Seven Deadly Sins'], movie: { params: { with_genres: '27|53|9648', without_genres: '10751' }, keywords: ['ghost', 'haunted house', 'paranormal', 'poltergeist', 'haunting', 'paranormal investigation', 'demonic possession'] }, tv: { keywords: ['ghost', 'paranormal', 'haunted house', 'paranormal investigation'] } },
  { id: 'musicals', title: 'Musicals', tint: '#7a2a72', movie: { keywords: ['musical'] } },

  { id: 'family', title: 'Family Movie Night', tint: '#2a6a8c', movie: { params: { with_genres: '10751' }, pages: 10 }, tv: { params: { with_genres: '10762' } } },
  { id: 'disney', title: 'Disney', tint: '#234f9a', movie: { params: { with_companies: '2|6125' }, pages: 10 } },
  { id: 'pixar', title: 'Pixar', tint: '#1c6f9e', movie: { params: { with_companies: '3' }, pages: 4 } },
  { id: 'anime', title: 'Anime', tint: '#94472c', movie: { keywords: ['anime'] }, tv: { keywords: ['anime'], pages: 8 } },
  { id: 'shorts', title: 'Short Films', tint: '#6b3f2c', movie: { params: { 'with_runtime.gte': '2', 'with_runtime.lte': '40', 'vote_count.gte': '10' }, keywords: ['short film', 'short', 'animated short'] } },

  { id: 'myths', title: 'Gods & Gladiators', tint: '#6a5232', leaveOut: ['The Mask'], movie: { keywords: ['greek mythology', 'ancient greece', 'ancient rome', 'roman empire', 'gladiator', 'norse mythology', 'viking', 'mythology'] }, tv: { keywords: ['greek mythology', 'ancient rome', 'roman empire', 'viking', 'norse mythology', 'mythology'] } },
  { id: 'egypt', title: 'Ancient Egypt', tint: '#8a6420', leaveOut: ['Hotel Transylvania'], movie: { params: { 'vote_count.gte': '10' }, keywords: ['ancient egypt', 'pharaoh', 'mummy', 'egyptian mythology', 'pyramid'] }, tv: { params: { 'vote_count.gte': '3' }, keywords: ['ancient egypt', 'pharaoh', 'egyptian mythology'] } },
  { id: 'books', title: 'From the Bookshelf', tint: '#54361f', movie: { keywords: ['based on novel or book'], pages: 10 }, tv: { keywords: ['based on novel or book'] } },
  { id: 'comics', title: 'From the Comics', tint: '#96401e', movie: { keywords: ['based on comic', 'based on graphic novel'] }, tv: { keywords: ['based on comic', 'based on graphic novel'] } },
  { id: 'true-stories', title: 'True Stories', tint: '#46505c', movie: { keywords: ['based on true story'], pages: 10 }, tv: { keywords: ['based on true story'] } },
  { id: 'women-directors', title: 'Directed by Women', tint: '#2f6660', movie: { keywords: ['woman director'], pages: 10 } },
  { id: 'sports', title: 'Sports Stories', tint: '#2b6b3c', leaveOut: ['Edward Scissorhands', 'The Sopranos', 'xXx', 'Alita'], movie: { params: { 'vote_count.gte': '30' }, keywords: ['sports', 'american football', 'football (soccer)', 'basketball', 'baseball', 'boxing', 'ice hockey', 'sports drama', 'underdog', 'extreme sports', 'surfing', 'golf', 'cycling', 'motorsport'] }, tv: { keywords: ['sports', 'american football', 'football (soccer)', 'basketball', 'boxing', 'extreme sports'] } },
  { id: 'documentaries', title: 'Eye-Opening Documentaries', tint: '#7a4b2a', leaveOut: ['Seven Deadly Sins', 'American Animals', 'Harry Potter', 'Friends'], movie: { params: { with_genres: '99', without_genres: '35,10402,16,28' } }, tv: { params: { with_genres: '99', without_genres: '16,35,10759,10764' } } },
  { id: 'nature', title: 'Wild Planet', tint: '#3f6a2c', movie: { params: { with_genres: '99', 'vote_count.gte': '10' }, keywords: ['nature', 'wildlife', 'nature documentary', 'environment', 'climate change', 'ocean', 'animals', 'environmentalism'] }, tv: { params: { with_genres: '99', 'vote_count.gte': '5' }, keywords: ['nature', 'wildlife', 'nature documentary', 'environment', 'climate change', 'ocean', 'animals'] } },
  { id: 'influencers', title: 'Going Viral', tint: '#8a4a6c', movie: { params: { 'vote_count.gte': '10', without_genres: '27,28,878' }, keywords: ['influencer', 'social media', 'youtuber', 'social media influencer', 'vlogger', 'viral video'] }, tv: { params: { 'vote_count.gte': '5' }, keywords: ['influencer', 'social media', 'youtuber', 'social media influencer'] } },
  { id: 'christian', title: 'Christian Stories', tint: '#5f5a70', movie: { params: { 'vote_count.gte': '10', without_genres: '878,27,53,14,35' }, keywords: ['christian', 'christianity', 'christian film', 'jesus christ', 'bible', 'biblical epic', 'christian faith'] }, tv: { params: { 'vote_count.gte': '3' }, keywords: ['christian', 'christianity', 'jesus christ', 'bible'] } },
  { id: 'islamic', title: 'Muslim Stories', tint: '#8a5f3c', leaveOut: ['Religulous'], movie: { params: { 'vote_count.gte': '10', without_genres: '28,53,10752,27,80' }, keywords: ['islam', 'muslim', 'ramadan', 'islamic history'] }, tv: { params: { 'vote_count.gte': '3', without_genres: '10759,10768,80' }, keywords: ['islam', 'muslim', 'ramadan', 'islamic history'] } },
];
