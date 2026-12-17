#include <Geode/Geode.hpp>
#include <Geode/modify/MenuLayer.hpp>
#include <Geode/modify/LevelPage.hpp>
#include <Geode/modify/PlayLayer.hpp>
#include <Geode/modify/LevelInfoLayer.hpp>
#include <Geode/modify/LevelBrowserLayer.hpp>
#include <Geode/modify/LevelSearchLayer.hpp>
#include <Geode/modify/OptionsLayer.hpp>
#include <Geode/modify/CreatorLayer.hpp>
#include <Geode/modify/AccountLayer.hpp>
#include <chrono>
#include <ctime>
using namespace geode::prelude;

namespace debt {
int last = 0, balance = -1;
bool shown = false;
constexpr int serial(int y,unsigned m,unsigned d) {
    using namespace std::chrono;
    return int(sys_days{year{y}/m/d}.time_since_epoch().count());
}
constexpr int charge(int amount,int oldDay,int today) {
    return today>oldDay ? amount-(today-oldDay) : amount;
}
static_assert(charge(-1,40,40)==-1 && charge(-1,40,43)==-4);
static_assert(charge(-1+3,40,42)==0 && charge(0,42,41)==0);
static_assert(charge(0,serial(2026,12,31),serial(2027,1,1))==-1);
static_assert(charge(0,serial(2028,2,28),serial(2028,3,1))==-2);
int date() {
    auto t = std::time(nullptr);
    std::tm local{};
#ifdef _WIN32
    localtime_s(&local, &t);
#else
    localtime_r(&t, &local);
#endif
    using namespace std::chrono;
    return serial(1900+local.tm_year,local.tm_mon+1,local.tm_mday);
}
void save() {
    auto mod = Mod::get();
    mod->setSavedValue("date", last);
    mod->setSavedValue("balance", balance);
    if (auto result = mod->saveData(); !result)
        log::error("Demon Debt save failed");
}
bool sync() {
    int today = date();
    if (!last) {
        last = Mod::get()->getSavedValue<int>("date",today);
        balance = Mod::get()->getSavedValue<int>("balance",-1);
        if (last == today) save();
    }
    if (today<=last) return false;
    shown=false;
    balance=charge(balance,last,today);
    last = today;
    save();
    return true;
}
bool locked() { sync(); return balance<0; }
std::string value() { return (balance>0 ? "+" : "") + std::to_string(balance); }
void popup() {
    sync();
    auto msg = balance<0 ? fmt::format("Finish <cr>{}</c> new Demon{} to unlock GD.",-balance,balance==-1?"":"s") :
        balance==0 ? std::string("<cg>All paid up!</c> GD unlocked.") :
        fmt::format("<cg>{}</c> midnight{} covered.",balance,balance==1?"":"s");
    auto alert = FLAlertLayer::create(nullptr, "Demon Debt",
        "\n\n\n"+msg+"\n<cy>-1</c> at local midnight. <cg>+1</c> per first clear.", "OK", nullptr, 340.f);
    auto size = CCDirector::sharedDirector()->getWinSize();
    CCPoint center{size.width*.5f,size.height*.5f};
    auto icon = GJDifficultySprite::create(6,GJDifficultyName::Short);
    icon->setPosition(center + CCPoint{-34,22});
    alert->m_mainLayer->addChild(icon,10);
    auto label = CCLabelBMFont::create(value().c_str(),"bigFont.fnt");
    label->setPosition(center + CCPoint{25,22});
    label->setColor(balance<0 ? ccColor3B{255,85,80}:ccColor3B{110,255,140});
    label->limitLabelWidth(78.f,1.f,.35f);
    alert->m_mainLayer->addChild(label,10);
    alert->show();
}
bool block() {
    if (!locked()) return false;
    popup(); return true;
}
bool demon(GJGameLevel* l) {
    return l && (l->m_levelType==GJLevelType::Saved || l->m_levelType==GJLevelType::SearchResult)
        && l->m_levelID.value()>0 && l->m_demon.value()!=0 && l->m_stars.value()==10;
}
std::string key(int id) { return "clear-"+std::to_string(id); }
bool fresh(GJGameLevel* l) {
    if(!demon(l)) return false;
    int id=l->m_levelID.value();
    auto stats=GameStatsManager::sharedState();
    auto saved=GameLevelManager::sharedState()->getSavedLevel(id);
    return !Mod::get()->hasSavedValue(key(id)) && l->m_normalPercent.value()<100
        && (!saved || saved->m_normalPercent.value()<100)
        && !stats->hasCompletedOnlineLevel(id) && !stats->hasCompletedLevel(l)
        && !stats->hasCompletedDemonLevel(l) && !stats->hasCompletedGauntletLevel(id);
}
void filter(GJSearchObject* q) {
    if (!q) return;
    q->m_searchType=SearchType::Search;
    q->m_difficulty="-2";
    q->m_uncompletedFilter=true;
    q->m_starFilter=true;
    q->m_completedFilter=q->m_noStarFilter=false;
}
void browse() {
    auto q=GJSearchObject::create(SearchType::Search,"");
    filter(q);
    CCDirector::sharedDirector()->replaceScene(CCTransitionFade::create(.35f,LevelBrowserLayer::scene(q)));
}
}
class $modify(DebtMenu, MenuLayer) {
    bool init() {
        if(!MenuLayer::init()) return false;
        debt::sync();
        schedule(schedule_selector(DebtMenu::tickDebt),.5f);
        return true;
    }
    void tickDebt(float) {
        if(debt::sync() || !debt::shown) {
            debt::shown=true;
            debt::popup();
        }
    }
    void onPlay(CCObject* s) {
        if(debt::locked()) return debt::browse();
        MenuLayer::onPlay(s);
    }
    void onCreator(CCObject* s) {
        if(debt::locked()) {
            CCDirector::sharedDirector()->replaceScene(CCTransitionFade::create(.35f,LevelSearchLayer::scene(0)));
            return;
        }
        MenuLayer::onCreator(s);
    }
    void onFacebook(CCObject* s) { if(!debt::block()) MenuLayer::onFacebook(s); }
    void onDiscord(CCObject* s) { if(!debt::block()) MenuLayer::onDiscord(s); }
    void onTwitter(CCObject* s) { if(!debt::block()) MenuLayer::onTwitter(s); }
    void onTwitch(CCObject* s) { if(!debt::block()) MenuLayer::onTwitch(s); }
    void onYouTube(CCObject* s) { if(!debt::block()) MenuLayer::onYouTube(s); }
    void onNewgrounds(CCObject* s) { if(!debt::block()) MenuLayer::onNewgrounds(s); }
    void onRobTop(CCObject* s) { if(!debt::block()) MenuLayer::onRobTop(s); }
    void onGarage(CCObject* s) { if(!debt::block()) MenuLayer::onGarage(s); }
    void onMyProfile(CCObject* s) { if(!debt::block()) MenuLayer::onMyProfile(s); }
    void onDaily(CCObject* s) { if(!debt::block()) MenuLayer::onDaily(s); }
    void onStats(CCObject* s) { if(!debt::block()) MenuLayer::onStats(s); }
    void onAchievements(CCObject* s) { if(!debt::block()) MenuLayer::onAchievements(s); }
    void onOptions(CCObject* s) { if(!debt::block()) MenuLayer::onOptions(s); }
    void onNews(CCObject* s) { if(!debt::block()) MenuLayer::onNews(s); }
};
class $modify(DebtPage,LevelPage) {
    void onPlay(CCObject* s) { if(!debt::block()) LevelPage::onPlay(s); }
};
class $modify(DebtOptions,OptionsLayer) {
    void onAccount(CCObject* s) { if(!debt::block()) OptionsLayer::onAccount(s); }
};
class $modify(DebtAccount,AccountLayer) {
    void onMore(CCObject* s) { if(!debt::block()) AccountLayer::onMore(s); }
    void onLogin(CCObject* s) { if(!debt::block()) AccountLayer::onLogin(s); }
};
class $modify(DebtCreator,CreatorLayer) {
    void onAdventureMap(CCObject* s) { if(!debt::block()) CreatorLayer::onAdventureMap(s); }
    void onChallenge(CCObject* s) { if(!debt::block()) CreatorLayer::onChallenge(s); }
    void onDailyLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onDailyLevel(s); }
    void onEventLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onEventLevel(s); }
    void onFeaturedLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onFeaturedLevels(s); }
    void onGauntlets(CCObject* s) { if(!debt::block()) CreatorLayer::onGauntlets(s); }
    void onLeaderboards(CCObject* s) { if(!debt::block()) CreatorLayer::onLeaderboards(s); }
    void onMapPacks(CCObject* s) { if(!debt::block()) CreatorLayer::onMapPacks(s); }
    void onMyLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onMyLevels(s); }
    void onPaths(CCObject* s) { if(!debt::block()) CreatorLayer::onPaths(s); }
    void onSavedLevels(CCObject* s) { if(!debt::block()) CreatorLayer::onSavedLevels(s); }
    void onSecretVault(CCObject* s) { if(!debt::block()) CreatorLayer::onSecretVault(s); }
    void onTopLists(CCObject* s) { if(!debt::block()) CreatorLayer::onTopLists(s); }
    void onTreasureRoom(CCObject* s) { if(!debt::block()) CreatorLayer::onTreasureRoom(s); }
    void onWeeklyLevel(CCObject* s) { if(!debt::block()) CreatorLayer::onWeeklyLevel(s); }
};
class $modify(DebtSearch,LevelSearchLayer) {
    void toggleDifficulty(CCObject* s) {
        auto button = typeinfo_cast<CCNode*>(s);
        bool demon = button && (button->getID() == "demon-filter-button" ||
            (button->getID().empty() && (button->getTag() == 6 || button->getTag() == -2)));
        if(debt::locked() && !demon) {
            Notification::create("Select Demon while in debt",NotificationIcon::Info)->show();
            return;
        }
        LevelSearchLayer::toggleDifficulty(s);
    }
    void onSearchUser(CCObject* s) { if(!debt::block()) LevelSearchLayer::onSearchUser(s); }
    GJSearchObject* getSearchObject(SearchType type, std::string query) {
        auto q=LevelSearchLayer::getSearchObject(type,query);
        if(debt::locked()) debt::filter(q);
        return q;
    }
};
class $modify(DebtBrowser,LevelBrowserLayer) {
    bool init(GJSearchObject* q) {
        if(debt::locked()) debt::filter(q);
        return LevelBrowserLayer::init(q);
    }
    void loadPage(GJSearchObject* q) {
        if(debt::locked()) debt::filter(q);
        LevelBrowserLayer::loadPage(q);
    }
    void loadLevelsFinished(CCArray* levels,char const* key,int type) {
        if(!levels || !debt::locked()) return LevelBrowserLayer::loadLevelsFinished(levels,key,type);
        auto filtered=CCArray::create();
        for(auto obj: CCArrayExt<CCObject*>(levels)) {
            if(debt::fresh(typeinfo_cast<GJGameLevel*>(obj))) filtered->addObject(obj);
        }
        LevelBrowserLayer::loadLevelsFinished(filtered,key,type);
    }
};
class $modify(DebtInfo,LevelInfoLayer) {
    void onPlay(CCObject* s) {
        if(debt::locked() && !debt::fresh(m_level)) return debt::popup();
        LevelInfoLayer::onPlay(s);
    }
    void onGarage(CCObject* s) { if(!debt::block()) LevelInfoLayer::onGarage(s); }
    void onEdit(CCObject* s) { if(!debt::block()) LevelInfoLayer::onEdit(s); }
};
class $modify(DebtPlay,PlayLayer) {
    struct Fields { int candidate=0; bool leaving=false; };
    bool init(GJGameLevel* l,bool skip) {
        bool eligible=debt::fresh(l);
        if(!PlayLayer::init(l,skip)) return false;
        if(eligible) m_fields->candidate=l->m_levelID.value();
        schedule(schedule_selector(DebtPlay::checkDebt),.25f);
        return true;
    }
    void checkDebt(float) {
        if(!m_fields->leaving && !m_fields->candidate && !m_hasCompletedLevel && debt::locked()) {
            m_fields->leaving=true;
            onQuit();
        }
    }
    void levelComplete() {
        int id=m_fields->candidate;
        bool valid=id && !m_isPracticeMode && !m_isTestMode && debt::demon(m_level)
            && id==m_level->m_levelID.value() && !Mod::get()->hasSavedValue(debt::key(id));
        PlayLayer::levelComplete();
        if(valid && m_level->m_normalPercent.value()>=100 && GameStatsManager::sharedState()->hasCompletedLevel(m_level)) {
            debt::sync();
            Mod::get()->setSavedValue(debt::key(id),true);
            ++debt::balance;
            debt::save();
            m_fields->candidate=0;
            Notification::create("Demon +1   |   "+debt::value(),NotificationIcon::Success)->show();
        }
    }
};
